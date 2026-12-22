package it.pagopa.pn.ec.notificationtracker.service;

import io.awspring.cloud.sqs.listener.acknowledgement.Acknowledgement;
import it.pagopa.pn.ec.configurationproperties.PnEcConfig;
import it.pagopa.pn.ec.commons.constant.Status;
import it.pagopa.pn.ec.commons.exception.InvalidNextStatusException;
import it.pagopa.pn.ec.commons.model.dto.MacchinaStatiDecodeResponseDto;
import it.pagopa.pn.ec.commons.model.dto.MacchinaStatiValidateStatoResponseDto;
import it.pagopa.pn.ec.commons.model.dto.NotificationTrackerQueueDto;
import it.pagopa.pn.ec.commons.model.pojo.request.PresaInCaricoInfo;
import it.pagopa.pn.ec.commons.model.pojo.request.StepError;
import it.pagopa.pn.ec.commons.rest.call.ec.gestorerepository.GestoreRepositoryCall;
import it.pagopa.pn.ec.commons.rest.call.machinestate.CallMacchinaStati;
import it.pagopa.pn.ec.commons.service.SqsService;
import it.pagopa.pn.ec.commons.utils.RestUtils;
import it.pagopa.pn.ec.notificationtracker.service.impl.NotificationTrackerMessageReceiver;
import it.pagopa.pn.ec.repositorymanager.model.entity.DiscoveredAddress;
import it.pagopa.pn.ec.repositorymanager.model.entity.*;
import it.pagopa.pn.ec.repositorymanager.model.pojo.Patch;
import it.pagopa.pn.ec.repositorymanager.model.pojo.Request;
import it.pagopa.pn.ec.repositorymanager.service.RequestService;
import it.pagopa.pn.ec.rest.v1.dto.*;
import it.pagopa.pn.ec.testutils.annotation.SpringBootTestWebEnv;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.annotation.DirtiesContext;
import reactor.core.publisher.Mono;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import static it.pagopa.pn.ec.commons.constant.Status.*;
import static it.pagopa.pn.ec.commons.model.pojo.request.StepError.StepErrorEnum.EVENT_BRIDGE_PUBLISH_STEP;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTestWebEnv
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class NotificationTrackerMessageReceiverTest {
    @Autowired
    private NotificationTrackerMessageReceiver notificationTrackerMessageReceiver;
    @Autowired
    private RequestService requestService;
    @Autowired
    private PnEcConfig pnEcConfig;
    @MockitoSpyBean
    private PutEvents putEvents;
    @MockitoSpyBean
    private SqsAsyncClient sqsAsyncClient;
    @MockitoSpyBean
    private SqsService sqsService;
    @MockitoSpyBean
    private NotificationTrackerService notificationTrackerService;
    @MockitoBean
    private CallMacchinaStati callMacchinaStati;
    @MockitoBean
    private GestoreRepositoryCall gestoreRepositoryCall;
    @MockitoBean
    Acknowledgement acknowledgment;
    @Autowired
    RestUtils restUtils;
    @Autowired
    private ObjectMapper objectMapper;
    private static final String SMS_REQUEST_IDX = "SMS_REQUEST_IDX";
    private static final String EMAIL_REQUEST_IDX = "EMAIL_REQUEST_IDX";
    private static final String PEC_REQUEST_IDX = "PEC_REQUEST_IDX";
    private static final String PAPER_REQUEST_IDX = "PAPER_REQUEST_IDX";
    private static final String SERCQ_REQUEST_IDX = "SERCQ_REQUEST_IDX";
    private static final String PAPER_REQUEST_IDX_DUPLICATE = "PAPER_REQUEST_IDX_DUPLICATE";
    private static final String PAPER_REQUEST_IDX_FASE2 = "PAPER_REQUEST_IDX_FASE2";
    private static final String PAPER_REQUEST_IDX_PRINTER_DU = "PAPER_REQUEST_IDX_PRINTER_DU";
    private static final String CLIENT_ID = "CLIENT_ID";
    private static final String EXTERNAL_CHANNEL_REWORK_OUTCOME_EVENT = "ExternalChannelReworkOutcomeEvent";
    private static final String PEC_DUPLICATE_ID = "PEC_DUPLICATE_ID";
    private static final String PEC_DUPLICATE_SYSTEM = "PEC_DUPLICATE_SYSTEM";
    private static final String PEC_SENT_LOGIC_STATUS = "C000";

    private static final List<JSONObject> stateMachine = new ArrayList<>();

    private static DynamoDbTable<RequestPersonal> requestPersonalDynamoDbTable;
    private static DynamoDbTable<RequestMetadata> requestMetadataDynamoDbTable;

    @BeforeAll
    static void initialize(@Autowired DynamoDbEnhancedClient dynamoDbTestEnhancedClient,
                                  @Autowired PnEcConfig gestoreRepositoryPnEcConfig) throws IOException, JSONException {
        buildStateMachine();

        var gestoreRepositoryDynamoDbTableName = gestoreRepositoryPnEcConfig.getDynamo().getRepositoryManager();
        requestPersonalDynamoDbTable = dynamoDbTestEnhancedClient.table(gestoreRepositoryDynamoDbTableName.getRichiestePersonalName(),
                TableSchema.fromBean(RequestPersonal.class));
        requestMetadataDynamoDbTable = dynamoDbTestEnhancedClient.table(gestoreRepositoryDynamoDbTableName.getRichiesteMetadataName(),
                TableSchema.fromBean(RequestMetadata.class));

        insertSmsRequest();
        insertEmailRequest();
        insertPecRequest();
        insertPaperRequest();
        insertSercqRequest();
        insertPaperRequestRework();
        insertPaperRequestDuplicate();
        insertPaperRequestFase2();
        insertPaperRequestPrinterDu();
    }

    @BeforeEach
    void mockBeans() {
        when(gestoreRepositoryCall.getRichiesta(anyString(), anyString())).thenAnswer(invocation -> {
            String clientId = invocation.getArgument(0);
            String requestId = invocation.getArgument(1);
            Request request = requestService.getRequest(clientId, requestId).block();
            RequestDto requestDto = restUtils.entityToDto(request, RequestDto.class);
            return Mono.just(requestDto);
        });

        when(gestoreRepositoryCall.patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class))).thenAnswer(invocation -> {
            String clientId = invocation.getArgument(0);
            String requestId = invocation.getArgument(1);
            EventsDto eventsDto = invocation.getArgument(2);
            PatchDto patchDto = new PatchDto().event(eventsDto);
            Patch patch = restUtils.entityToDto(patchDto, Patch.class);
            Request request = requestService.patchRequest(clientId, requestId, patch).block();
            RequestDto requestDto = restUtils.entityToDto(request, RequestDto.class);
            return Mono.just(requestDto);
        });

    }

    private void mockStatusDecode() {
        when(callMacchinaStati.statusDecode(anyString(), anyString(), anyString())).thenAnswer(invocation -> {

            var processId = invocation.getArgument(1);
            var statusToDecode = invocation.getArgument(2);

            var statusArray = stateMachine.stream().filter(jsonObject -> {
                        try {
                            var processClientId = jsonObject.getJSONObject("processClientId").get("S");
                            var currStatus = jsonObject.getJSONObject("currStatus").get("S");
                            return processClientId.equals(processId) && currStatus.equals(statusToDecode);
                        } catch (JSONException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .map(jsonObject -> {
                        try {
                            String[] statuses = new String[2];
                            statuses[0] = (String) jsonObject.getJSONObject("externalStatus").get("S");
                            var logicStatus = jsonObject.optJSONObject("logicStatus");
                            if (logicStatus != null)
                                statuses[1] = (String) logicStatus.get("S");
                            else statuses[1] = null;
                            return statuses;
                        } catch (JSONException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .findFirst()
                    .get();

            return Mono.just(MacchinaStatiDecodeResponseDto.builder().externalStatus(statusArray[0]).logicStatus(statusArray[1]).build());
        });
    }

    private Stream<Arguments> provideArguments() {
        return Stream.of(Arguments.of(SMS_REQUEST_IDX, pnEcConfig.getCommons().getTransactionProcess().getSms(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoSmsName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoSmsErratoName()),
                Arguments.of(EMAIL_REQUEST_IDX, pnEcConfig.getCommons().getTransactionProcess().getEmail(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoEmailName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoEmailErratoName()),
                Arguments.of(PEC_REQUEST_IDX, pnEcConfig.getCommons().getTransactionProcess().getPec(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecErratoName()),
                Arguments.of(SERCQ_REQUEST_IDX, pnEcConfig.getCommons().getTransactionProcess().getSercq(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoSercqName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoSercqErratoName())
        );
    }

    @ParameterizedTest
    @MethodSource("provideArguments")
    void digitalNtOk(String requestId, String processId, String statoQueueName, String statoDlqQueueName) {
        ClientConfigurationInternalDto clientConfig = new ClientConfigurationInternalDto();
        when(gestoreRepositoryCall.getClientConfiguration(anyString())).thenReturn(Mono.just(clientConfig));
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        NotificationTrackerQueueDto notificationTrackerQueueDto = receiveDigitalObjectMessage(requestId, processId, SENT, new GeneratedMessageDto().id("id").system("system").location("location"));

        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, processId, statoQueueName, statoDlqQueueName, acknowledgment);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(processId), any(String.class));
    }

    @ParameterizedTest
    @MethodSource("provideArguments")
    void digitalNtGeneratedMessageNullOk(String requestId, String processId, String statoQueueName, String statoDlqQueueName) {
        ClientConfigurationInternalDto clientConfig = new ClientConfigurationInternalDto();
        when(gestoreRepositoryCall.getClientConfiguration(anyString())).thenReturn(Mono.just(clientConfig));
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        NotificationTrackerQueueDto notificationTrackerQueueDto = receiveDigitalObjectMessage(requestId, processId, SENT, null);

        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, processId, statoQueueName, statoDlqQueueName, acknowledgment);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(processId), anyString());

    }

    @ParameterizedTest
    @MethodSource("provideArguments")
    void digitalNtStatusValidationAndSqsSendKo(String requestId, String processId, String statoQueueName, String statoDlqQueueName) {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.error(new InvalidNextStatusException("", "", "", "")));
        Mockito.doReturn(CompletableFuture.failedFuture(SqsException.builder().build())).when(sqsAsyncClient).sendMessage(any(SendMessageRequest.class));
        mockStatusDecode();

        //THEN
        NotificationTrackerQueueDto notificationTrackerQueueDto = receiveDigitalObjectMessage(requestId, processId, SENT,null);

        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, processId, statoQueueName, statoDlqQueueName, acknowledgment);
    }

    @ParameterizedTest
    @MethodSource("provideArguments")
    void digitalNtFromErrorOk(String requestId, String processId, String statoQueueName, String statoDlqQueueName) {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(requestId).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).generatedMessage(new GeneratedMessageDto().id("id").system("system").location("location"));
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), digitalProgressStatusDto);
        receiveDigitalObjectFromErrorQueue(requestId, processId, notificationTrackerQueueDto);

        //THEN
        verify(notificationTrackerService, times(1)).handleMessageFromErrorQueue(notificationTrackerQueueDto, statoQueueName, acknowledgment);
        verify(sqsService, times(1)).send(statoQueueName, notificationTrackerQueueDto);
    }

    @ParameterizedTest
    @MethodSource("provideArguments")
    void digitalNtFromErrorKo(String requestId, String processId, String statoQueueName, String statoDlqQueueName) {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(requestId).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).generatedMessage(new GeneratedMessageDto().id("id").system("system").location("location"));
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), digitalProgressStatusDto);
        notificationTrackerQueueDto.getDigitalProgressStatusDto().setEventTimestamp(OffsetDateTime.now().minusDays(1));
        receiveDigitalObjectFromErrorQueue(requestId, processId, notificationTrackerQueueDto);

        verify(notificationTrackerService, times(1)).handleMessageFromErrorQueue(notificationTrackerQueueDto, statoQueueName, acknowledgment);
        verify(sqsService, times(0)).send(anyString(), any(NotificationTrackerQueueDto.class));
    }

    @Test
    void paperNtOk() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).discoveredAddress(new DiscoveredAddressDto()).attachments(List.of(new AttachmentsProgressEventDto().id("id"))).courier("recapitista1").productType("AR");
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);
        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, pnEcConfig.getCommons().getTransactionProcess().getPaper(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoErratoName(), acknowledgment);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPaper()),any(String.class));

    }

    @Test
    void paperNtFromErrorOk() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).courier("recapitista2");
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectFromErrorQueue(notificationTrackerQueueDto, acknowledgment);
        verify(notificationTrackerService, times(1)).handleMessageFromErrorQueue(notificationTrackerQueueDto, pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), acknowledgment);
        verify(sqsService, times(1)).send(pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), notificationTrackerQueueDto);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5})
    void paperNtStatusValidationKo(Integer retry) {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).courier("recapitista3");
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);
        notificationTrackerQueueDto.setRetry(retry);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.error(new InvalidNextStatusException("", "", "", "")));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);
        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, pnEcConfig.getCommons().getTransactionProcess().getPaper(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoErratoName(), acknowledgment);
        verify(sqsService, times(1)).send(any(), any());
    }

    @Test
    void paperNtFromErrorKo() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).courier("recapitista4");
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);
        notificationTrackerQueueDto.getPaperProgressStatusDto().setStatusDateTime(OffsetDateTime.now().minusDays(1));

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectFromErrorQueue(notificationTrackerQueueDto, acknowledgment);
        verify(notificationTrackerService, times(1)).handleMessageFromErrorQueue(notificationTrackerQueueDto, pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), acknowledgment);
        verify(sqsService, times(0)).send(anyString(), any(NotificationTrackerQueueDto.class));
    }

    @Test
    void pecNtAddressError() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        NotificationTrackerQueueDto notificationTrackerQueueDto = receiveDigitalObjectMessage(PEC_REQUEST_IDX, pnEcConfig.getCommons().getTransactionProcess().getPec(), ADDRESS_ERROR, new GeneratedMessageDto().id("id").system("system").location("location"));

        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, pnEcConfig.getCommons().getTransactionProcess().getPec(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecErratoName(), acknowledgment);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPec()),any(String.class));
    }

    @Test
    void ntNullLogicStatusOk() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant());
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        when(callMacchinaStati.statusDecode(anyString(), anyString(), anyString())).thenReturn(Mono.just(MacchinaStatiDecodeResponseDto.builder().externalStatus("EXT_STATUS").build()));


        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);
        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, pnEcConfig.getCommons().getTransactionProcess().getPaper(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoErratoName(), acknowledgment);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(0)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPaper()),any(String.class));

    }

    @Test
    void paperNtOkRework() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX+"rework").xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant())
                .discoveredAddress(new DiscoveredAddressDto())
                .attachments(List.of(new AttachmentsProgressEventDto().id("id"))).courier("recapitista1").productType("AR");

        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);
        verify(notificationTrackerService, times(1)).handleRequestStatusChange(notificationTrackerQueueDto, pnEcConfig.getCommons().getTransactionProcess().getPaper(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoName(), pnEcConfig.getNotificationTracker().getSqsQueue().getStatoCartaceoErratoName(), acknowledgment);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));

        verify(putEvents, times(1))
                .putEventExternal(any(SingleStatusUpdate.class),
                        eq(pnEcConfig.getCommons().getTransactionProcess().getPaper()),
                        eq(EXTERNAL_CHANNEL_REWORK_OUTCOME_EVENT));
    }

    @Test
    void paperNtOkPropagatesIsDuplicateToPublishedEvent() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX_DUPLICATE).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant())
                .discoveredAddress(new DiscoveredAddressDto())
                .attachments(List.of(new AttachmentsProgressEventDto().id("id")))
                .courier("recapitistaDuplicate")
                .productType("AR")
                .isDuplicate(true);
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);

        ArgumentCaptor<SingleStatusUpdate> singleStatusUpdateCaptor = ArgumentCaptor.forClass(SingleStatusUpdate.class);
        verify(putEvents, times(1)).putEventExternal(singleStatusUpdateCaptor.capture(), eq(pnEcConfig.getCommons().getTransactionProcess().getPaper()), any(String.class));

        SingleStatusUpdate capturedSingleStatusUpdate = singleStatusUpdateCaptor.getValue();
        Assertions.assertEquals(Boolean.TRUE, capturedSingleStatusUpdate.getAnalogMail().getIsDuplicate());
    }

    @Test
    void paperNtOkPropagatesPrinterAndDuToPublishedEvent() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        String printer = "printer123456789abc";
        String du = "du123456789abc";

        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX_PRINTER_DU).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant())
                .discoveredAddress(new DiscoveredAddressDto())
                .attachments(List.of(new AttachmentsProgressEventDto().id("id")))
                .courier("recapitistaPrinterDu")
                .productType("AR")
                .printer(printer)
                .du(du);
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);

        ArgumentCaptor<SingleStatusUpdate> singleStatusUpdateCaptor = ArgumentCaptor.forClass(SingleStatusUpdate.class);
        verify(putEvents, times(1)).putEventExternal(singleStatusUpdateCaptor.capture(), eq(pnEcConfig.getCommons().getTransactionProcess().getPaper()), any(String.class));

        SingleStatusUpdate capturedSingleStatusUpdate = singleStatusUpdateCaptor.getValue();
        Assertions.assertEquals(printer, capturedSingleStatusUpdate.getAnalogMail().getPrinter());
        Assertions.assertEquals(du, capturedSingleStatusUpdate.getAnalogMail().getDu());
    }

    @Test
    void paperNtOkPropagatesSourceTypeAndOriginTypeToPublishedEvent() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());

        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX_FASE2).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant())
                .discoveredAddress(new DiscoveredAddressDto())
                .attachments(List.of(new AttachmentsProgressEventDto().id("id").sourceType("SCANNED").originType("DUPLICATED")))
                .courier("recapitistaFase2")
                .productType("AR");
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        //WHEN
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        //THEN
        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);

        ArgumentCaptor<SingleStatusUpdate> singleStatusUpdateCaptor = ArgumentCaptor.forClass(SingleStatusUpdate.class);
        verify(putEvents, times(1)).putEventExternal(singleStatusUpdateCaptor.capture(), eq(pnEcConfig.getCommons().getTransactionProcess().getPaper()), any(String.class));

        AttachmentDetails attachment = singleStatusUpdateCaptor.getValue().getAnalogMail().getAttachments().get(0);
        Assertions.assertEquals("SCANNED", attachment.getSourceType());
        Assertions.assertEquals("DUPLICATED", attachment.getOriginType());
    }


    @Test
    void pecNtPutEventsKo_resentWithPublishStepAndAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();
        doReturn(Mono.error(new RuntimeException("putEvents ko"))).when(putEvents).putEventExternal(any(SingleStatusUpdate.class), anyString(), anyString());
        doReturn(Mono.just(SendMessageResponse.builder().build())).when(sqsService).send(anyString(), any(NotificationTrackerQueueDto.class));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, OffsetDateTime.now(), "PEC_T5_ID");

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPec()), anyString());
        ArgumentCaptor<NotificationTrackerQueueDto> resentDtoCaptor = ArgumentCaptor.forClass(NotificationTrackerQueueDto.class);
        verify(sqsService, times(1)).send(eq(pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecName()), resentDtoCaptor.capture());
        Assertions.assertEquals(EVENT_BRIDGE_PUBLISH_STEP, resentDtoCaptor.getValue().getStepError().getStep());
        Assertions.assertEquals(1, resentDtoCaptor.getValue().getRetry());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPutEventsKoAfterFiveRetries_resentToErrorQueue() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();
        doReturn(Mono.error(new RuntimeException("putEvents ko"))).when(putEvents).putEventExternal(any(SingleStatusUpdate.class), anyString(), anyString());
        doReturn(Mono.just(SendMessageResponse.builder().build())).when(sqsService).send(anyString(), any(NotificationTrackerQueueDto.class));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, OffsetDateTime.now(), "PEC_T5_ID");
        notificationTrackerQueueDto.setRetry(5);

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        ArgumentCaptor<NotificationTrackerQueueDto> resentDtoCaptor = ArgumentCaptor.forClass(NotificationTrackerQueueDto.class);
        verify(sqsService, times(1)).send(eq(pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecErratoName()), resentDtoCaptor.capture());
        verify(sqsService, never()).send(eq(pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecName()), any(NotificationTrackerQueueDto.class));
        Assertions.assertEquals(EVENT_BRIDGE_PUBLISH_STEP, resentDtoCaptor.getValue().getStepError().getStep());
        Assertions.assertEquals(6, resentDtoCaptor.getValue().getRetry());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void sercqNtPutEventsKo_noResendNoAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();
        doReturn(Mono.error(new RuntimeException("putEvents ko"))).when(putEvents).putEventExternal(any(SingleStatusUpdate.class), anyString(), anyString());
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(SERCQ_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant());
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo, SENT.getStatusTransactionTableCompliant(), digitalProgressStatusDto);

        Assertions.assertThrows(RuntimeException.class, () -> notificationTrackerMessageReceiver.receiveSercqObjectMessage(notificationTrackerQueueDto, acknowledgment));

        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getSercq()), anyString());
        verify(sqsService, never()).send(anyString(), any(NotificationTrackerQueueDto.class));
        verify(acknowledgment, never()).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStep_publishWithoutValidationOrPatchAndAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        mockStatusDecode();
        OffsetDateTime eventTimestamp = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        mockGetRichiestaWithEvents(List.of(buildPecEvent(SENT, eventTimestamp, PEC_DUPLICATE_ID)));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, eventTimestamp, PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(callMacchinaStati, never()).statusValidation(anyString(), anyString(), anyString(), anyString());
        verify(gestoreRepositoryCall, never()).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPec()), anyString());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtSameEventWithoutPublishStep_discardedWithoutPatchOrPublishAndAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        mockStatusDecode();
        OffsetDateTime eventTimestamp = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        mockGetRichiestaWithEvents(List.of(buildPecEvent(SENT, eventTimestamp, PEC_DUPLICATE_ID)));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, eventTimestamp, PEC_DUPLICATE_ID);

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(gestoreRepositoryCall, never()).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, never()).putEventExternal(any(SingleStatusUpdate.class), anyString(), anyString());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStepWithLaterEvent_publishesFoundEvent() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        mockStatusDecode();
        OffsetDateTime eventTimestamp = OffsetDateTime.now().minusMinutes(5).truncatedTo(ChronoUnit.SECONDS);
        OffsetDateTime laterEventTimestamp = eventTimestamp.plusMinutes(3);
        mockGetRichiestaWithEvents(List.of(buildPecEvent(SENT, eventTimestamp, PEC_DUPLICATE_ID),
                                           buildPecEvent(ERROR, laterEventTimestamp, "PEC_LATER_ID")));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, eventTimestamp, PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());
        String pecProcessId = pnEcConfig.getCommons().getTransactionProcess().getPec();

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        ArgumentCaptor<SingleStatusUpdate> singleStatusUpdateCaptor = ArgumentCaptor.forClass(SingleStatusUpdate.class);
        verify(putEvents, times(1)).putEventExternal(singleStatusUpdateCaptor.capture(), eq(pecProcessId), anyString());
        LegalMessageSentDetails legalMessageSentDetails = singleStatusUpdateCaptor.getValue().getDigitalLegal();
        Assertions.assertEquals(eventTimestamp, legalMessageSentDetails.getEventTimestamp());
        Assertions.assertEquals(LegalMessageSentDetails.EventCodeEnum.fromValue(PEC_SENT_LOGIC_STATUS), legalMessageSentDetails.getEventCode());
        Assertions.assertEquals(PEC_DUPLICATE_ID, legalMessageSentDetails.getGeneratedMessage().getId());
    }

    @Test
    void pecNtPublishStepEventNotFound_processedNormally() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, OffsetDateTime.now(), "PEC_NOT_FOUND_ID");
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(callMacchinaStati, times(1)).statusValidation(anyString(), anyString(), anyString(), anyString());
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPec()), anyString());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStepPutEventsKo_resentAgainAndAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        mockStatusDecode();
        doReturn(Mono.error(new RuntimeException("putEvents ko"))).when(putEvents).putEventExternal(any(SingleStatusUpdate.class), anyString(), anyString());
        doReturn(Mono.just(SendMessageResponse.builder().build())).when(sqsService).send(anyString(), any(NotificationTrackerQueueDto.class));
        OffsetDateTime eventTimestamp = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        mockGetRichiestaWithEvents(List.of(buildPecEvent(SENT, eventTimestamp, PEC_DUPLICATE_ID)));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, eventTimestamp, PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());
        notificationTrackerQueueDto.setRetry(1);

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(gestoreRepositoryCall, never()).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPec()), anyString());
        ArgumentCaptor<NotificationTrackerQueueDto> resentDtoCaptor = ArgumentCaptor.forClass(NotificationTrackerQueueDto.class);
        verify(sqsService, times(1)).send(eq(pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecName()), resentDtoCaptor.capture());
        Assertions.assertEquals(EVENT_BRIDGE_PUBLISH_STEP, resentDtoCaptor.getValue().getStepError().getStep());
        Assertions.assertEquals(2, resentDtoCaptor.getValue().getRetry());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStepNullLogicStatus_noPublishAndAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        when(callMacchinaStati.statusDecode(anyString(), anyString(), anyString())).thenReturn(Mono.just(MacchinaStatiDecodeResponseDto.builder().externalStatus("EXT_STATUS").build()));
        OffsetDateTime eventTimestamp = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        mockGetRichiestaWithEvents(List.of(buildPecEvent(SENT, eventTimestamp, PEC_DUPLICATE_ID)));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, eventTimestamp, PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(callMacchinaStati, times(1)).statusDecode(anyString(), anyString(), anyString());
        verify(gestoreRepositoryCall, never()).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, never()).putEventExternal(any(SingleStatusUpdate.class), anyString(), anyString());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStepWithoutGeneratedMessage_publishWithoutPatchAndAck() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        mockStatusDecode();
        OffsetDateTime eventTimestamp = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        mockGetRichiestaWithEvents(List.of(new EventsDto().digProgrStatus(new DigitalProgressStatusDto().status(ADDRESS_ERROR.getStatusTransactionTableCompliant())
                                                                                                         .eventTimestamp(eventTimestamp))));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(ADDRESS_ERROR, eventTimestamp, PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.getDigitalProgressStatusDto().setGeneratedMessage(null);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());
        String pecProcessId = pnEcConfig.getCommons().getTransactionProcess().getPec();

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(callMacchinaStati, never()).statusValidation(anyString(), anyString(), anyString(), anyString());
        verify(gestoreRepositoryCall, never()).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        ArgumentCaptor<SingleStatusUpdate> singleStatusUpdateCaptor = ArgumentCaptor.forClass(SingleStatusUpdate.class);
        verify(putEvents, times(1)).putEventExternal(singleStatusUpdateCaptor.capture(), eq(pecProcessId), anyString());
        Assertions.assertEquals(eventTimestamp, singleStatusUpdateCaptor.getValue().getDigitalLegal().getEventTimestamp());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtSameEventWithoutGeneratedMessageRedelivered_processedAgain() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();
        OffsetDateTime eventTimestamp = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        mockGetRichiestaWithEvents(List.of(new EventsDto().digProgrStatus(new DigitalProgressStatusDto().status(ADDRESS_ERROR.getStatusTransactionTableCompliant())
                                                                                                         .eventTimestamp(eventTimestamp))));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(ADDRESS_ERROR, eventTimestamp, PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.getDigitalProgressStatusDto().setGeneratedMessage(null);

        notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);

        verify(callMacchinaStati, times(1)).statusValidation(anyString(), anyString(), anyString(), anyString());
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), any(EventsDto.class));
        verify(putEvents, times(1)).putEventExternal(any(SingleStatusUpdate.class), eq(pnEcConfig.getCommons().getTransactionProcess().getPec()), anyString());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStepFromErrorQueue_resentToStatoKeepingPublishStep() {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        doReturn(Mono.just(SendMessageResponse.builder().build())).when(sqsService).send(anyString(), any(NotificationTrackerQueueDto.class));
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, OffsetDateTime.now(), PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());
        notificationTrackerQueueDto.setRetry(6);

        notificationTrackerMessageReceiver.receivePecObjectFromErrorQueue(notificationTrackerQueueDto, acknowledgment);

        ArgumentCaptor<NotificationTrackerQueueDto> resentDtoCaptor = ArgumentCaptor.forClass(NotificationTrackerQueueDto.class);
        verify(sqsService, times(1)).send(eq(pnEcConfig.getNotificationTracker().getSqsQueue().getStatoPecName()), resentDtoCaptor.capture());
        Assertions.assertEquals(EVENT_BRIDGE_PUBLISH_STEP, resentDtoCaptor.getValue().getStepError().getStep());
        Assertions.assertEquals(0, resentDtoCaptor.getValue().getRetry());
        verify(acknowledgment, times(1)).acknowledgeAsync();
    }

    @Test
    void pecNtPublishStepMessage_jsonRoundTripKeepsStep() throws JsonProcessingException {
        NotificationTrackerQueueDto notificationTrackerQueueDto = buildPecQueueDto(SENT, OffsetDateTime.now(), PEC_DUPLICATE_ID);
        notificationTrackerQueueDto.setStepError(StepError.builder().step(EVENT_BRIDGE_PUBLISH_STEP).build());

        String json = objectMapper.writeValueAsString(notificationTrackerQueueDto);
        NotificationTrackerQueueDto readDto = objectMapper.readValue(json, NotificationTrackerQueueDto.class);

        Assertions.assertTrue(json.contains("\"EVENT_BRIDGE_PUBLISH_STEP\""));
        Assertions.assertEquals(EVENT_BRIDGE_PUBLISH_STEP, readDto.getStepError().getStep());
    }

    private EventsDto buildPecEvent(Status status, OffsetDateTime eventTimestamp, String generatedMessageId) {
        return new EventsDto().digProgrStatus(new DigitalProgressStatusDto().status(status.getStatusTransactionTableCompliant())
                                                                           .eventTimestamp(eventTimestamp)
                                                                           .generatedMessage(new GeneratedMessageDto().id(generatedMessageId)
                                                                                                                      .system(PEC_DUPLICATE_SYSTEM)));
    }

    private void mockGetRichiestaWithEvents(List<EventsDto> eventsList) {
        RequestDto requestDto = new RequestDto().requestIdx(PEC_REQUEST_IDX)
                                                .xPagopaExtchCxId(CLIENT_ID)
                                                .statusRequest(BOOKED.getStatusTransactionTableCompliant())
                                                .requestMetadata(new RequestMetadataDto().eventsList(eventsList));
        doReturn(Mono.just(requestDto)).when(gestoreRepositoryCall).getRichiesta(anyString(), anyString());
    }

    private NotificationTrackerQueueDto buildPecQueueDto(Status nextStatus, OffsetDateTime eventTimestamp, String generatedMessageId) {
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PEC_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant())
                                                                                          .generatedMessage(new GeneratedMessageDto().id(generatedMessageId)
                                                                                                                                     .system(PEC_DUPLICATE_SYSTEM));
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo,
                                                                                                                                       nextStatus.getStatusTransactionTableCompliant(),
                                                                                                                                       digitalProgressStatusDto);
        notificationTrackerQueueDto.getDigitalProgressStatusDto().setEventTimestamp(eventTimestamp);
        return notificationTrackerQueueDto;
    }

    private NotificationTrackerQueueDto receiveDigitalObjectMessage(String requestId, String processId, Status nextStatus, GeneratedMessageDto generatedMessageDto) {
        //GIVEN
        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(requestId).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).generatedMessage(generatedMessageDto);
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo, nextStatus.getStatusTransactionTableCompliant(), digitalProgressStatusDto);

        //THEN
        switch (processId) {
            case "SMS" ->
                    notificationTrackerMessageReceiver.receiveSMSObjectMessage(notificationTrackerQueueDto, acknowledgment);
            case "EMAIL" ->
                    notificationTrackerMessageReceiver.receiveEmailObjectMessage(notificationTrackerQueueDto, acknowledgment);
            case "PEC" ->
                    notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);
            case "SERCQ" ->
                    notificationTrackerMessageReceiver.receiveSercqObjectMessage(notificationTrackerQueueDto,acknowledgment);
        }

        return notificationTrackerQueueDto;
    }

    private void receiveDigitalObjectFromErrorQueue(String requestId, String processId, NotificationTrackerQueueDto notificationTrackerQueueDto) {

        //THEN
        switch (processId) {
            case "SMS" ->
                    notificationTrackerMessageReceiver.receiveSMSObjectFromErrorQueue(notificationTrackerQueueDto, acknowledgment);
            case "EMAIL" ->
                    notificationTrackerMessageReceiver.receiveEmailObjectFromErrorQueue(notificationTrackerQueueDto, acknowledgment);
            case "PEC" ->
                    notificationTrackerMessageReceiver.receivePecObjectFromErrorQueue(notificationTrackerQueueDto, acknowledgment);
            case "SERCQ" ->
                    notificationTrackerMessageReceiver.receiveSercqObjectFromErrorQueue(notificationTrackerQueueDto,acknowledgment);
        }

    }

    private static void insertSmsRequest() {
        var concatRequestId = CLIENT_ID + "~" + SMS_REQUEST_IDX;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestPersonal(DigitalRequestPersonal.builder().build()).build()));
        Events event = Events.builder().digProgrStatus(DigitalProgressStatus.builder().status(BOOKED.getStatusTransactionTableCompliant()).eventTimestamp(OffsetDateTime.now()).build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestMetadata(DigitalRequestMetadata.builder().channel("SMS").build()).build()));
    }

    private static void insertEmailRequest() {
        var concatRequestId = CLIENT_ID + "~" + EMAIL_REQUEST_IDX;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestPersonal(DigitalRequestPersonal.builder().build()).build()));
        Events event = Events.builder().digProgrStatus(DigitalProgressStatus.builder().status(BOOKED.getStatusTransactionTableCompliant()).eventTimestamp(OffsetDateTime.now()).build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestMetadata(DigitalRequestMetadata.builder().channel("EMAIL").build()).build()));
    }

    private static void insertPecRequest() {
        var concatRequestId = CLIENT_ID + "~" + PEC_REQUEST_IDX;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestPersonal(DigitalRequestPersonal.builder().build()).build()));
        Events event = Events.builder().digProgrStatus(DigitalProgressStatus.builder().status(BOOKED.getStatusTransactionTableCompliant()).eventTimestamp(OffsetDateTime.now()).build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestMetadata(DigitalRequestMetadata.builder().channel("PEC").build()).build()));
    }

    private static void insertSercqRequest() {
        var concatRequestId = CLIENT_ID + "~" + SERCQ_REQUEST_IDX;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestPersonal(DigitalRequestPersonal.builder().build()).build()));
        Events event = Events.builder().digProgrStatus(DigitalProgressStatus.builder().status(BOOKED.getStatusTransactionTableCompliant()).eventTimestamp(OffsetDateTime.now()).build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).digitalRequestMetadata(DigitalRequestMetadata.builder().channel("SERCQ").build()).build()));
    }

    private static void insertPaperRequest() {
        var concatRequestId = CLIENT_ID + "~" + PAPER_REQUEST_IDX;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestPersonal(PaperRequestPersonal.builder().build()).build()));
        Events event = Events.builder().paperProgrStatus(PaperProgressStatus.builder()
                .status(BOOKED.getStatusTransactionTableCompliant())
                .statusDateTime(OffsetDateTime.now())
                // .attachments(List.of(new PaperProgressStatusEventAttachments()))
                .discoveredAddress(new DiscoveredAddress())
                .build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestMetadata(PaperRequestMetadata.builder().build()).build()));
    }

    private static void insertPaperRequestDuplicate() {
        var concatRequestId = CLIENT_ID + "~" + PAPER_REQUEST_IDX_DUPLICATE;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestPersonal(PaperRequestPersonal.builder().build()).build()));
        Events event = Events.builder().paperProgrStatus(PaperProgressStatus.builder()
                .status(BOOKED.getStatusTransactionTableCompliant())
                .statusDateTime(OffsetDateTime.now())
                .discoveredAddress(new DiscoveredAddress())
                .build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestMetadata(PaperRequestMetadata.builder().build()).build()));
    }

    private static void insertPaperRequestPrinterDu() {
        var concatRequestId = CLIENT_ID + "~" + PAPER_REQUEST_IDX_PRINTER_DU;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestPersonal(PaperRequestPersonal.builder().build()).build()));
        Events event = Events.builder().paperProgrStatus(PaperProgressStatus.builder()
                .status(BOOKED.getStatusTransactionTableCompliant())
                .statusDateTime(OffsetDateTime.now())
                .discoveredAddress(new DiscoveredAddress())
                .build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestMetadata(PaperRequestMetadata.builder().build()).build()));
    }

    private static void insertPaperRequestFase2() {
        var concatRequestId = CLIENT_ID + "~" + PAPER_REQUEST_IDX_FASE2;
        requestPersonalDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestPersonal.builder().requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestPersonal(PaperRequestPersonal.builder().build()).build()));
        Events event = Events.builder().paperProgrStatus(PaperProgressStatus.builder()
                .status(BOOKED.getStatusTransactionTableCompliant())
                .statusDateTime(OffsetDateTime.now())
                .discoveredAddress(new DiscoveredAddress())
                .build()).build();
        requestMetadataDynamoDbTable.putItem(requestBuilder -> requestBuilder.item(RequestMetadata.builder().eventsList(List.of(event)).requestId(concatRequestId).xPagopaExtchCxId(CLIENT_ID).paperRequestMetadata(PaperRequestMetadata.builder().build()).build()));
    }

    private static void insertPaperRequestRework() {
        var concatRequestId = CLIENT_ID + "~" + PAPER_REQUEST_IDX+"rework";
        requestPersonalDynamoDbTable.putItem(RequestPersonal.builder()
                .requestId(concatRequestId)
                .xPagopaExtchCxId(CLIENT_ID)
                .paperRequestPersonal(PaperRequestPersonal.builder().build())
                .build());
        PaperRequestMetadata paperMetadata = PaperRequestMetadata.builder().isOpenReworkRequest(true).build();
        Events event = Events.builder().paperProgrStatus(PaperProgressStatus.builder().status(BOOKED.getStatusTransactionTableCompliant()).statusDateTime(OffsetDateTime.now()).build()).build();

        requestMetadataDynamoDbTable.putItem(RequestMetadata.builder()
                .requestId(concatRequestId)
                .xPagopaExtchCxId(CLIENT_ID)
                .eventsList(List.of(event))
                .paperRequestMetadata(paperMetadata)
                .build());
    }

    private static void buildStateMachine() throws IOException, JSONException {
        BufferedReader br = null;
        br = new BufferedReader(new FileReader("src/test/resources/statemachine/StateMachines.json"));
        String line;
        while ((line = br.readLine()) != null) {
            JSONObject object = new JSONObject(line);
            stateMachine.add(object);
        }
    }

    private static final String ERROR_DETAILS_TEXT = "Exception in 'lavorazioneRichiestaTest()' - confidential provider failure text";

    private final ObjectMapper externalEventObjectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private Stream<Arguments> provideDigitalArgumentsWithExternalEvent() {
        return provideArguments().filter(arguments -> SMS_REQUEST_IDX.equals(arguments.get()[0]) || PEC_REQUEST_IDX.equals(arguments.get()[0]));
    }

    private SingleStatusUpdate captureExternalEvent(String processId) {
        ArgumentCaptor<SingleStatusUpdate> captor = ArgumentCaptor.forClass(SingleStatusUpdate.class);
        verify(putEvents, times(1)).putEventExternal(captor.capture(), eq(processId), any(String.class));
        return captor.getValue();
    }

    private void assertErrorDetailsNotExposed(SingleStatusUpdate singleStatusUpdate) throws JsonProcessingException {
        String json = externalEventObjectMapper.writeValueAsString(singleStatusUpdate);
        Assertions.assertFalse(json.contains("errorDetails"));
        Assertions.assertFalse(json.contains(ERROR_DETAILS_TEXT));
    }

    @ParameterizedTest
    @MethodSource("provideDigitalArgumentsWithExternalEvent")
    void digitalNtErrorWithErrorDetails_externalEventDoesNotExposeErrorDetails(String requestId, String processId, String statoQueueName, String statoDlqQueueName) throws JsonProcessingException {
        when(gestoreRepositoryCall.getClientConfiguration(anyString())).thenReturn(Mono.just(new ClientConfigurationInternalDto()));
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(requestId).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).errorDetails(ERROR_DETAILS_TEXT);
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo, ERROR.getStatusTransactionTableCompliant(), digitalProgressStatusDto);

        if (SMS_REQUEST_IDX.equals(requestId)) {
            notificationTrackerMessageReceiver.receiveSMSObjectMessage(notificationTrackerQueueDto, acknowledgment);
        } else {
            notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);
        }

        SingleStatusUpdate externalEvent = captureExternalEvent(processId);
        assertErrorDetailsNotExposed(externalEvent);
        if (SMS_REQUEST_IDX.equals(requestId)) {
            Assertions.assertNull(externalEvent.getDigitalCourtesy().getEventDetails());
        } else {
            Assertions.assertNull(externalEvent.getDigitalLegal().getEventDetails());
        }
    }

    @ParameterizedTest
    @MethodSource("provideDigitalArgumentsWithExternalEvent")
    void digitalNtErrorWithErrorDetails_patchOnRepositoryKeepsErrorDetails(String requestId, String processId, String statoQueueName, String statoDlqQueueName) {
        when(gestoreRepositoryCall.getClientConfiguration(anyString())).thenReturn(Mono.just(new ClientConfigurationInternalDto()));
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(requestId).xPagopaExtchCxId(CLIENT_ID).build();
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant()).errorDetails(ERROR_DETAILS_TEXT);
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoDigital(presaInCaricoInfo, ERROR.getStatusTransactionTableCompliant(), digitalProgressStatusDto);

        if (SMS_REQUEST_IDX.equals(requestId)) {
            notificationTrackerMessageReceiver.receiveSMSObjectMessage(notificationTrackerQueueDto, acknowledgment);
        } else {
            notificationTrackerMessageReceiver.receivePecObjectMessage(notificationTrackerQueueDto, acknowledgment);
        }

        ArgumentCaptor<EventsDto> captor = ArgumentCaptor.forClass(EventsDto.class);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), captor.capture());
        Assertions.assertEquals(ERROR.getStatusTransactionTableCompliant(), captor.getValue().getDigProgrStatus().getStatus());
        Assertions.assertEquals(ERROR_DETAILS_TEXT, captor.getValue().getDigProgrStatus().getErrorDetails());
    }

    @Test
    void paperNtErrorWithErrorDetails_externalEventDoesNotExposeErrorDetails() throws JsonProcessingException {
        Mockito.when(acknowledgment.acknowledgeAsync()).thenReturn(CompletableFuture.completedFuture(null));
        Mockito.when(sqsService.send(anyString(), any(NotificationTrackerQueueDto.class))).thenReturn(Mono.empty());
        when(callMacchinaStati.statusValidation(anyString(), anyString(), anyString(), anyString())).thenReturn(Mono.just(new MacchinaStatiValidateStatoResponseDto()));
        mockStatusDecode();

        PresaInCaricoInfo presaInCaricoInfo = PresaInCaricoInfo.builder().requestIdx(PAPER_REQUEST_IDX).xPagopaExtchCxId(CLIENT_ID).build();
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto().status(RETRY.getStatusTransactionTableCompliant())
                .discoveredAddress(new DiscoveredAddressDto())
                .attachments(List.of(new AttachmentsProgressEventDto().id("id")))
                .courier("recapitista1")
                .productType("AR")
                .errorDetails(ERROR_DETAILS_TEXT);
        NotificationTrackerQueueDto notificationTrackerQueueDto = NotificationTrackerQueueDto.createNotificationTrackerQueueDtoPaper(presaInCaricoInfo, ERROR.getStatusTransactionTableCompliant(), paperProgressStatusDto);

        notificationTrackerMessageReceiver.receiveCartaceoObjectMessage(notificationTrackerQueueDto, acknowledgment);

        SingleStatusUpdate externalEvent = captureExternalEvent(pnEcConfig.getCommons().getTransactionProcess().getPaper());
        assertErrorDetailsNotExposed(externalEvent);
        Assertions.assertNull(externalEvent.getAnalogMail().getStatusDescription());
        ArgumentCaptor<EventsDto> captor = ArgumentCaptor.forClass(EventsDto.class);
        verify(gestoreRepositoryCall, times(1)).patchRichiestaEvent(anyString(), anyString(), captor.capture());
        Assertions.assertEquals(ERROR_DETAILS_TEXT, captor.getValue().getPaperProgrStatus().getErrorDetails());
    }

}
