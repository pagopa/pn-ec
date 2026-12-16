package it.pagopa.pn.ec.notificationtracker.service.impl;


import io.awspring.cloud.sqs.listener.acknowledgement.Acknowledgement;
import it.pagopa.pn.ec.configurationproperties.PnEcConfig;
import it.pagopa.pn.ec.commons.exception.InvalidNextStatusException;
import it.pagopa.pn.ec.commons.exception.RepositoryManagerException;
import it.pagopa.pn.ec.commons.exception.sqs.SqsMaxTimeElapsedException;
import it.pagopa.pn.ec.commons.model.dto.MacchinaStatiDecodeResponseDto;
import it.pagopa.pn.ec.commons.model.dto.NotificationTrackerQueueDto;
import it.pagopa.pn.ec.commons.model.pojo.request.StepError;
import it.pagopa.pn.ec.commons.rest.call.ec.gestorerepository.GestoreRepositoryCall;
import it.pagopa.pn.ec.commons.rest.call.machinestate.CallMacchinaStati;
import it.pagopa.pn.ec.commons.service.SqsService;
import it.pagopa.pn.ec.notificationtracker.service.NotificationTrackerService;
import it.pagopa.pn.ec.notificationtracker.service.PutEvents;
import it.pagopa.pn.ec.rest.v1.dto.*;
import lombok.CustomLog;
import org.jetbrains.annotations.NotNull;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;
import java.time.OffsetDateTime;
import java.util.*;

import static it.pagopa.pn.ec.commons.model.pojo.request.StepError.StepErrorEnum.EVENT_BRIDGE_PUBLISH_STEP;
import static it.pagopa.pn.ec.commons.utils.CompareUtils.*;
import static it.pagopa.pn.ec.commons.utils.LogUtils.*;
import static it.pagopa.pn.ec.commons.utils.RequestUtils.concatRequestId;
import static java.time.temporal.ChronoUnit.SECONDS;


@Service
@CustomLog
public class NotificationTrackerServiceImpl implements NotificationTrackerService {

    private final PutEvents putEvents;
    private final GestoreRepositoryCall gestoreRepositoryCall;
    private final CallMacchinaStati callMachinaStati;
    private final SqsService sqsService;
    private final PnEcConfig.Commons.TransactionProcess transactionProcessProperties;
    private final PnEcConfig.NotificationTracker.SqsQueue notificationTrackerSqsName;
    private final PnEcConfig.Email.Ses sesConfigurationProperties;
    private static final String EXTERNAL_CHANNEL_REWORK_OUTCOME_EVENT = "ExternalChannelReworkOutcomeEvent";
    private static final String EXTERNAL_CHANNEL_OUTCOME_EVENT = "ExternalChannelOutcomeEvent";

    public NotificationTrackerServiceImpl(PutEvents putEvents, GestoreRepositoryCall gestoreRepositoryCall,
                                          CallMacchinaStati callMachinaStati, SqsService sqsService,
                                          PnEcConfig pnEcConfig) {
        this.putEvents = putEvents;
        this.gestoreRepositoryCall = gestoreRepositoryCall;
        this.callMachinaStati = callMachinaStati;
        this.sqsService = sqsService;
        this.transactionProcessProperties = pnEcConfig.getCommons().getTransactionProcess();
        this.notificationTrackerSqsName = pnEcConfig.getNotificationTracker().getSqsQueue();
        this.sesConfigurationProperties = pnEcConfig.getEmail().getSes();
    }

    @Override
    public Mono<Void> handleRequestStatusChange(NotificationTrackerQueueDto notificationTrackerQueueDto, String processId,
                                                String ntStatoQueueName, String ntStatoErroreQueueName, Acknowledgement acknowledgment) {
        var nextStatus = notificationTrackerQueueDto.getNextStatus();
        var xPagopaExtchCxId = notificationTrackerQueueDto.getXPagopaExtchCxId();
        String sRequestId = notificationTrackerQueueDto.getRequestIdx();
        var concatRequestId=concatRequestId(xPagopaExtchCxId, sRequestId);

        log.info(INVOKING_OPERATION_LABEL_WITH_ARGS,NT_HANDLE_REQUEST_STATUS_CHANGE, concatRequestId);

        return gestoreRepositoryCall.getRichiesta(xPagopaExtchCxId, sRequestId)

                                     // Check if the incoming event is equals to the last event that was worked on.
                                    .flatMap(requestDto ->
                                    {
                                        List<EventsDto> eventsList = requestDto.getRequestMetadata().getEventsList();
                                        DigitalProgressStatusDto digitalProgressStatusDto = notificationTrackerQueueDto.getDigitalProgressStatusDto();

                                        if (Objects.isNull(eventsList) || eventsList.isEmpty() || digitalProgressStatusDto == null) {
                                            return Mono.just(requestDto);
                                        }

                                        if (notificationTrackerQueueDto.getStepError() != null && Objects.equals(notificationTrackerQueueDto.getStepError().getStep(), EVENT_BRIDGE_PUBLISH_STEP)) {
                                            Optional<EventsDto> sameEvent = findSameEvent(eventsList, digitalProgressStatusDto, nextStatus);
                                            log.debug(NT_HANDLE_REQUEST_STATUS_CHANGE + "'{}' - findSameEvent : {}", concatRequestId, sameEvent.isPresent());
                                            if (sameEvent.isPresent()) {
                                                var eventToRepublish = sameEvent.get();
                                                log.info(NT_HANDLE_REQUEST_STATUS_CHANGE + "'{}' - EVENT_BRIDGE_PUBLISH_STEP message, publishing the registered event", concatRequestId);
                                                return callMachinaStati.statusDecode(xPagopaExtchCxId, processId, nextStatus)
                                                                       .filter(decodeResponse -> decodeResponse.getLogicStatus() != null)
                                                                       .flatMap(decodeResponse -> publishOrResend(notificationTrackerQueueDto, processId, xPagopaExtchCxId, requestDto, decodeResponse, eventToRepublish, ntStatoQueueName, ntStatoErroreQueueName, concatRequestId))
                                                                       .then(Mono.<RequestDto>empty());
                                            }
                                            return Mono.just(requestDto);
                                        }

                                        boolean sameEvent = isSameEvent(eventsList, digitalProgressStatusDto, nextStatus);
                                        log.debug(NT_HANDLE_REQUEST_STATUS_CHANGE + "'{}' - isSameEvent : {}", concatRequestId, sameEvent);
                                        if (sameEvent) {
                                            log.info(NT_HANDLE_REQUEST_STATUS_CHANGE + "'{}' - duplicate discarded", concatRequestId);
                                            return Mono.<RequestDto>empty();
                                        }

                                        return Mono.just(requestDto);
                                    })
//                                  Set status request to start status if is null
                                    .map(requestDto -> {
                                        if (requestDto.getStatusRequest() == null) {
                                            requestDto.setStatusRequest(transactionProcessProperties.getStartStatus());
                                        }
                                        return requestDto;
                                    })
                                    .zipWhen(requestDto -> callMachinaStati.statusValidation(xPagopaExtchCxId,
                                                                                             processId,
                                                                                             requestDto.getStatusRequest(),
                                                                                             notificationTrackerQueueDto.getNextStatus()))
                                    .flatMap(objects -> callMachinaStati.statusDecode(xPagopaExtchCxId,
                                                                                      processId,
                                                                                      notificationTrackerQueueDto.getNextStatus()))
                                    .zipWhen(macchinaStatiDecodeResponseDto -> {
                                        var logicStatus = macchinaStatiDecodeResponseDto.getLogicStatus();
                                        var paperProgressStatusDto = notificationTrackerQueueDto.getPaperProgressStatusDto();
                                        var digitalProgressStatusDto = notificationTrackerQueueDto.getDigitalProgressStatusDto();

                                        if (digitalProgressStatusDto != null) {
                                            OffsetDateTime eventTimestamp = digitalProgressStatusDto.getEventTimestamp();
                                            // Se lo stato è relativo a SERCQ, non bisogna troncare il timestamp.
                                            if (logicStatus != null && !logicStatus.startsWith("Q")) {
                                                eventTimestamp = eventTimestamp.truncatedTo(SECONDS);
                                            }
                                            digitalProgressStatusDto.status(nextStatus)
                                                                    .statusCode(logicStatus)
                                                                    .eventTimestamp(eventTimestamp);
                                        } else if (paperProgressStatusDto != null) {
                                            paperProgressStatusDto.status(nextStatus)
                                                                  .statusDescription(paperProgressStatusDto.getStatusDescription())
                                                                  .statusCode(macchinaStatiDecodeResponseDto.getLogicStatus())
                                                                  .statusDateTime(paperProgressStatusDto.getStatusDateTime()
                                                                                                        .truncatedTo(SECONDS))
                                                                  .courier(paperProgressStatusDto.getCourier());
                                        }

                                        return gestoreRepositoryCall.patchRichiestaEvent(notificationTrackerQueueDto.getXPagopaExtchCxId(),
                                                                                         notificationTrackerQueueDto.getRequestIdx(),
                                                                                         new EventsDto().digProgrStatus(digitalProgressStatusDto)
                                                                                                        .paperProgrStatus(paperProgressStatusDto));
                                    })
                                    .filter(objects -> objects.getT1().getLogicStatus() != null)
                                    .flatMap(objects -> {
                                        var eventsList = objects.getT2().getRequestMetadata().getEventsList();
                                        var lastEvent = eventsList.get(eventsList.size() - 1);
                                        return publishOrResend(notificationTrackerQueueDto, processId, xPagopaExtchCxId, objects.getT2(), objects.getT1(), lastEvent, ntStatoQueueName, ntStatoErroreQueueName, concatRequestId);
                                    })
                                    .then()
                                    .doOnError(InvalidNextStatusException.class, throwable -> log.debug(EXCEPTION_IN_PROCESS_FOR, NT_HANDLE_REQUEST_STATUS_CHANGE, concatRequestId, throwable, throwable.getMessage()))
                                    .onErrorResume(InvalidNextStatusException.class, e -> resend(notificationTrackerQueueDto, ntStatoQueueName, ntStatoErroreQueueName))
                                    .doOnSuccess(result -> {
                                        log.info(SUCCESSFUL_OPERATION_ON_LABEL, concatRequestId, NT_HANDLE_REQUEST_STATUS_CHANGE, result);
                                    })
                                    .then(Mono.defer(() -> Mono.fromFuture(acknowledgment.acknowledgeAsync())))
                                    .doOnError(throwable -> log.warn(EXCEPTION_IN_PROCESS_FOR, NT_HANDLE_REQUEST_STATUS_CHANGE, concatRequestId, throwable, throwable.getMessage()));
    }

    private Mono<Void> resend(NotificationTrackerQueueDto notificationTrackerQueueDto, String ntStatoQueueName, String ntStatoErroreQueueName) {
        var retry = notificationTrackerQueueDto.getRetry();
        notificationTrackerQueueDto.setRetry(retry + 1);
        if (retry < 5) {
            return sqsService.send(ntStatoQueueName, notificationTrackerQueueDto).then();
        } else {
            return sqsService.send(ntStatoErroreQueueName, notificationTrackerQueueDto).then();
        }
    }

    private Mono<Void> publishOrResend(NotificationTrackerQueueDto notificationTrackerQueueDto, String processId, String xPagopaExtchCxId,
                                       RequestDto requestDto, MacchinaStatiDecodeResponseDto macchinaStatiDecodeResponseDto, EventsDto eventToPublish,
                                       String ntStatoQueueName, String ntStatoErroreQueueName, String concatRequestId) {
        return buildAndPublishEvent(notificationTrackerQueueDto, processId, xPagopaExtchCxId, requestDto, macchinaStatiDecodeResponseDto, eventToPublish)
                .then()
                .onErrorResume(throwable -> {
                    if (!transactionProcessProperties.getPec().equals(processId)) {
                        return Mono.error(throwable);
                    }
                    log.warn(NT_HANDLE_REQUEST_STATUS_CHANGE + "'{}' - event publication failed, resending with step EVENT_BRIDGE_PUBLISH_STEP: {}", concatRequestId, throwable.getMessage());
                    var stepError = new StepError();
                    stepError.setStep(EVENT_BRIDGE_PUBLISH_STEP);
                    notificationTrackerQueueDto.setStepError(stepError);
                    return resend(notificationTrackerQueueDto, ntStatoQueueName, ntStatoErroreQueueName);
                });
    }

    private Mono<PutEventsResponse> buildAndPublishEvent(NotificationTrackerQueueDto notificationTrackerQueueDto, String processId, String xPagopaExtchCxId,
                                                         RequestDto requestDto, MacchinaStatiDecodeResponseDto macchinaStatiDecodeResponseDto, EventsDto eventToPublish) {
        SingleStatusUpdate singleStatusUpdate = new SingleStatusUpdate();

        if (notificationTrackerQueueDto.getDigitalProgressStatusDto() != null) {

            var lastEventUpdatedDigital = eventToPublish.getDigProgrStatus();

            DigitalMessageReference digitalMessageReference = null;
            var generatedMessage = lastEventUpdatedDigital.getGeneratedMessage();

            if (generatedMessage != null) {
                digitalMessageReference = new DigitalMessageReference();
                digitalMessageReference.setId(generatedMessage.getId());
                digitalMessageReference.setSystem(generatedMessage.getSystem());
                digitalMessageReference.setLocation(generatedMessage.getLocation());
            }

            if (transactionProcessProperties.getPec().equals(processId) || transactionProcessProperties.getSercq().equals(processId)) {

                LegalMessageSentDetails legalMessageSentDetails = createLegalMessageSentDetails(requestDto, macchinaStatiDecodeResponseDto, lastEventUpdatedDigital, digitalMessageReference);

                singleStatusUpdate.setDigitalLegal(legalMessageSentDetails);

            } else {

                CourtesyMessageProgressEvent courtesyMessageProgressEvent = createCourtesyMessageProgressEvent(requestDto, macchinaStatiDecodeResponseDto, lastEventUpdatedDigital, digitalMessageReference);

                singleStatusUpdate.setDigitalCourtesy(courtesyMessageProgressEvent);

            }
        } else {

            var lastEventUpdatedPaper = eventToPublish.getPaperProgrStatus();

            PaperProgressStatusEvent paperProgressStatusEvent = createPaperProgressStatusEvent(requestDto, macchinaStatiDecodeResponseDto, lastEventUpdatedPaper);

            var attachmentsDetailsList = new ArrayList<AttachmentDetails>();

            List<AttachmentsProgressEventDto> attachmentsProgressEventDtolist;

            if(!Objects.isNull(lastEventUpdatedPaper.getAttachments())) {
                attachmentsProgressEventDtolist = lastEventUpdatedPaper.getAttachments();
                for (AttachmentsProgressEventDto attachmentsProgressEventDto :
                        attachmentsProgressEventDtolist) {
                    var attachmentsDetails = createAttachmentDetails(attachmentsProgressEventDto);
                    attachmentsDetailsList.add(attachmentsDetails);
                }
            }
            paperProgressStatusEvent.setAttachments(attachmentsDetailsList);
            var lastDiscoveredAddress = lastEventUpdatedPaper.getDiscoveredAddress();
            if (!Objects.isNull(lastDiscoveredAddress)) {
                var discoveredAddress = createDiscoverdAddress(lastDiscoveredAddress);
                paperProgressStatusEvent.setDiscoveredAddress(discoveredAddress);
            }

            paperProgressStatusEvent.setClientRequestTimeStamp(lastEventUpdatedPaper.getClientRequestTimeStamp());

            singleStatusUpdate.setAnalogMail(paperProgressStatusEvent);
        }
        singleStatusUpdate.setClientId(requestDto.getxPagopaExtchCxId());
        singleStatusUpdate.setEventTimestamp(OffsetDateTime.now());

        String detailType = getDetailType(requestDto);

        if (transactionProcessProperties.getEmail().equals(processId)) {
            return gestoreRepositoryCall.getClientConfiguration(xPagopaExtchCxId)
                    .switchIfEmpty(Mono.defer(() -> {
                        log.warn("Client non trovato per xPagopaExtchCxId={}", xPagopaExtchCxId);
                        return Mono.error(new RepositoryManagerException.IdClientNotFoundException(xPagopaExtchCxId));
                    }))
                    .flatMap(clientDto -> {
                        log.debug("clientDto: {}", clientDto.getxPagopaExtchCxId());
                        List<String> sesEventsList = clientDto.getSesEventsList();
                        if (sesEventsList == null || sesEventsList.isEmpty()) {
                            sesEventsList = Arrays.stream(sesConfigurationProperties.getEventsListDefault().split(";")).toList();
                            log.debug("SesEventsList null per clientId: {}, uso EventsListDefault: {}", xPagopaExtchCxId, sesEventsList);
                        } else {
                            log.debug("SesEventsList configured for clientId {} = {}", xPagopaExtchCxId, sesEventsList);
                        }

                        var logicStatus = macchinaStatiDecodeResponseDto.getLogicStatus();
                        if (sesEventsList.contains(logicStatus)) {
                            log.info("Evento SES {} abilitato per clientId: {}, invio su EventBridge", logicStatus, xPagopaExtchCxId);
                            return putEvents.putEventExternal(singleStatusUpdate, processId, detailType);
                        } else {
                            log.info("Evento SES {} NON abilitato per clientId: {}, skip EventBridge", logicStatus, xPagopaExtchCxId);
                            return Mono.empty();
                        }
                    });
        }

        return putEvents.putEventExternal(singleStatusUpdate, processId, detailType);

    }

    @Override
    public Mono<Void> handleMessageFromErrorQueue(NotificationTrackerQueueDto notificationTrackerQueueDto,
                                                  String ntStatoQueueName, Acknowledgement acknowledgment) {
        var concatRequestId = concatRequestId(notificationTrackerQueueDto.getXPagopaExtchCxId(), notificationTrackerQueueDto.getRequestIdx());
        return Mono.just(notificationTrackerQueueDto)
                .flatMap(payload -> {
                    var digitalProgressStatusDto = payload.getDigitalProgressStatusDto();
                    var paperProgressStatusDto = payload.getPaperProgressStatusDto();

                    long elapsedTime = 0;
                    var now = OffsetDateTime.now();

                    if (digitalProgressStatusDto != null) {
                        elapsedTime = SECONDS.between(digitalProgressStatusDto.getEventTimestamp(), now);

                    } else elapsedTime = SECONDS.between(paperProgressStatusDto.getStatusDateTime(), now);

                    return elapsedTime > notificationTrackerSqsName.getElapsedTimeSeconds() ? Mono.error(new SqsMaxTimeElapsedException()) : Mono.just(payload);
                })
                .doOnNext(payload -> payload.setRetry(0))
                .flatMap(payload -> sqsService.send(ntStatoQueueName, payload))
                .doOnSuccess(result -> log.info(SUCCESSFUL_OPERATION_LABEL, concatRequestId, NT_HANDLE_MESSAGE_FROM_ERROR_QUEUE))
                .then(Mono.defer(() -> Mono.fromFuture(acknowledgment.acknowledgeAsync())))
                .doOnError(throwable -> log.warn(EXCEPTION_IN_PROCESS_FOR, NT_HANDLE_MESSAGE_FROM_ERROR_QUEUE, concatRequestId, throwable, throwable.getMessage()))
                .then();
    }


    private LegalMessageSentDetails createLegalMessageSentDetails(RequestDto requestDto, MacchinaStatiDecodeResponseDto macchinaStatiDecodeResponseDto, DigitalProgressStatusDto lastEventUpdatedDigital, DigitalMessageReference digitalMessageReference){
        LegalMessageSentDetails legalMessageSentDetails = new LegalMessageSentDetails();
        legalMessageSentDetails.setRequestId(requestDto.getRequestIdx());
        legalMessageSentDetails.setStatus(Enum.valueOf(ProgressEventCategory.class, macchinaStatiDecodeResponseDto.getExternalStatus()));
        legalMessageSentDetails.setEventCode(LegalMessageSentDetails.EventCodeEnum.fromValue(macchinaStatiDecodeResponseDto.getLogicStatus()));
        legalMessageSentDetails.setEventDetails(lastEventUpdatedDigital.getEventDetails());
        legalMessageSentDetails.setEventTimestamp(lastEventUpdatedDigital.getEventTimestamp());
        legalMessageSentDetails.setGeneratedMessage(digitalMessageReference);
        return legalMessageSentDetails;
    }

    private CourtesyMessageProgressEvent createCourtesyMessageProgressEvent(RequestDto requestDto, MacchinaStatiDecodeResponseDto macchinaStatiDecodeResponseDto, DigitalProgressStatusDto lastEventUpdatedDigital, DigitalMessageReference digitalMessageReference){
        CourtesyMessageProgressEvent courtesyMessageProgressEvent = new CourtesyMessageProgressEvent();
        courtesyMessageProgressEvent.setRequestId(requestDto.getRequestIdx());
        courtesyMessageProgressEvent.setStatus(Enum.valueOf(ProgressEventCategory.class, macchinaStatiDecodeResponseDto.getExternalStatus()));
        courtesyMessageProgressEvent.setEventCode(CourtesyMessageProgressEvent.EventCodeEnum.fromValue(macchinaStatiDecodeResponseDto.getLogicStatus()));
        courtesyMessageProgressEvent.setEventDetails(lastEventUpdatedDigital.getEventDetails());
        courtesyMessageProgressEvent.setEventTimestamp(lastEventUpdatedDigital.getEventTimestamp());
        courtesyMessageProgressEvent.setGeneratedMessage(digitalMessageReference);
        return courtesyMessageProgressEvent;

    }

    private PaperProgressStatusEvent createPaperProgressStatusEvent(RequestDto requestDto, MacchinaStatiDecodeResponseDto macchinaStatiDecodeResponseDto, PaperProgressStatusDto lastEventUpdatedPaper){
        PaperProgressStatusEvent paperProgressStatusEvent = new PaperProgressStatusEvent();
        paperProgressStatusEvent.setRequestId(requestDto.getRequestIdx());
        paperProgressStatusEvent.setRegisteredLetterCode(lastEventUpdatedPaper.getRegisteredLetterCode());
        paperProgressStatusEvent.setProductType(
                (lastEventUpdatedPaper.getProductType() == null || lastEventUpdatedPaper.getProductType().isEmpty())
                        ? requestDto.getRequestMetadata().getPaperRequestMetadata().getProductType()
                        : lastEventUpdatedPaper.getProductType()
        );
        paperProgressStatusEvent.setIun(lastEventUpdatedPaper.getIun());
        paperProgressStatusEvent.setStatusCode(macchinaStatiDecodeResponseDto.getLogicStatus());
        paperProgressStatusEvent.setStatusDescription(lastEventUpdatedPaper.getStatusDescription());
        paperProgressStatusEvent.setStatusDateTime(lastEventUpdatedPaper.getStatusDateTime());
        paperProgressStatusEvent.setDeliveryFailureCause(lastEventUpdatedPaper.getDeliveryFailureCause());
        paperProgressStatusEvent.setCourier(lastEventUpdatedPaper.getCourier());
        paperProgressStatusEvent.setPrinter(lastEventUpdatedPaper.getPrinter());
        paperProgressStatusEvent.setDu(lastEventUpdatedPaper.getDu());
        paperProgressStatusEvent.setIsDuplicate(lastEventUpdatedPaper.getIsDuplicate());
        return paperProgressStatusEvent;
    }

    private AttachmentDetails createAttachmentDetails(AttachmentsProgressEventDto attachmentsProgressEventDto){
        AttachmentDetails attachmentsDetails = new AttachmentDetails();
        attachmentsDetails.setSha256(attachmentsProgressEventDto.getSha256());
        attachmentsDetails.setId(attachmentsProgressEventDto.getId());
        attachmentsDetails.setDocumentType(attachmentsProgressEventDto.getDocumentType());
        attachmentsDetails.setUri(attachmentsProgressEventDto.getUri());
        attachmentsDetails.setDate(attachmentsProgressEventDto.getDate());
        attachmentsDetails.setSourceType(attachmentsProgressEventDto.getSourceType());
        attachmentsDetails.setOriginType(attachmentsProgressEventDto.getOriginType());
        return  attachmentsDetails;
    }

    private DiscoveredAddress createDiscoverdAddress(DiscoveredAddressDto lastDiscoveredAddress){
        DiscoveredAddress discoveredAddress = new DiscoveredAddress();
        discoveredAddress.setName(lastDiscoveredAddress.getName());
        discoveredAddress.setNameRow2(lastDiscoveredAddress.getNameRow2());
        discoveredAddress.setAddress(lastDiscoveredAddress.getAddress());
        discoveredAddress.setAddressRow2(lastDiscoveredAddress.getAddressRow2());
        discoveredAddress.setCap(lastDiscoveredAddress.getCap());
        discoveredAddress.setCity(lastDiscoveredAddress.getCity());
        discoveredAddress.setCity2(lastDiscoveredAddress.getCity2());
        discoveredAddress.setPr(lastDiscoveredAddress.getPr());
        discoveredAddress.setCountry(lastDiscoveredAddress.getCountry());
        return  discoveredAddress;
    }

    private static String getDetailType(RequestDto requestDto) {
        return Optional.ofNullable(requestDto)
                .map(RequestDto::getRequestMetadata)
                .map(RequestMetadataDto::getPaperRequestMetadata)
                .map(PaperRequestMetadataDto::getIsOpenReworkRequest)
                .filter(Boolean.TRUE::equals)
                .map(v -> EXTERNAL_CHANNEL_REWORK_OUTCOME_EVENT)
                .orElse(EXTERNAL_CHANNEL_OUTCOME_EVENT);
    }


}
