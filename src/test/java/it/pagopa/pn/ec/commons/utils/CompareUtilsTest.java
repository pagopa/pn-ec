package it.pagopa.pn.ec.commons.utils;

import it.pagopa.pn.ec.rest.v1.dto.*;
import it.pagopa.pn.ec.testutils.annotation.SpringBootTestWebEnv;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static it.pagopa.pn.ec.commons.constant.Status.ADDRESS_ERROR;
import static it.pagopa.pn.ec.commons.constant.Status.ERROR;
import static it.pagopa.pn.ec.commons.constant.Status.SENT;

@SpringBootTestWebEnv
class CompareUtilsTest {

    @Test
    void isSameEventDigitalOk() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto digitalProgressStatusDto = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now);
        EventsDto eventsDto = new EventsDto().digProgrStatus(digitalProgressStatusDto);

        boolean isSameEvent = CompareUtils.isSameEvent(List.of(eventsDto), digitalProgressStatusDto, SENT.getStatusTransactionTableCompliant());
        Assertions.assertTrue(isSameEvent);
    }

    @Test
    void findSameEventDigitalFoundAmongMultipleEvents() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEvent = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now);
        EventsDto otherEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("otherId").system("system"))
                .eventTimestamp(now.minusMinutes(1)));
        EventsDto sameEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now));
        EventsDto laterEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(ERROR.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("laterId").system("system"))
                .eventTimestamp(now.plusMinutes(1)));

        Optional<EventsDto> found = CompareUtils.findSameEvent(List.of(otherEvent, sameEvent, laterEvent), newEvent, SENT.getStatusTransactionTableCompliant());

        Assertions.assertTrue(found.isPresent());
        Assertions.assertSame(sameEvent, found.get());
    }

    @Test
    void findSameEventDigitalNotFound() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEvent = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now);
        EventsDto otherEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("otherId").system("system"))
                .eventTimestamp(now));

        Optional<EventsDto> found = CompareUtils.findSameEvent(List.of(otherEvent), newEvent, SENT.getStatusTransactionTableCompliant());

        Assertions.assertTrue(found.isEmpty());
    }

    @Test
    void findSameEventDigitalWithNullGeneratedMessageInList() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEvent = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now);
        EventsDto eventWithoutGeneratedMessage = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .eventTimestamp(now));
        EventsDto sameEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now));

        Optional<EventsDto> found = CompareUtils.findSameEvent(List.of(eventWithoutGeneratedMessage, sameEvent), newEvent, SENT.getStatusTransactionTableCompliant());

        Assertions.assertTrue(found.isPresent());
        Assertions.assertSame(sameEvent, found.get());
        Assertions.assertTrue(CompareUtils.findSameEvent(List.of(eventWithoutGeneratedMessage), newEvent, SENT.getStatusTransactionTableCompliant()).isEmpty());
    }

    @Test
    void findSameEventDigitalStopsAtFirstMatch() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEvent = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now);
        EventsDto sameEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now));
        EventsDto laterEventWithoutGeneratedMessageId = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().system("system"))
                .eventTimestamp(now));

        Optional<EventsDto> found = CompareUtils.findSameEvent(List.of(sameEvent, laterEventWithoutGeneratedMessageId), newEvent, SENT.getStatusTransactionTableCompliant());

        Assertions.assertTrue(found.isPresent());
        Assertions.assertSame(sameEvent, found.get());
    }

    @Test
    void findSameEventDigitalWithoutGeneratedMessageOnBothEvents() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEvent = new DigitalProgressStatusDto()
                .status(ADDRESS_ERROR.getStatusTransactionTableCompliant())
                .eventTimestamp(now);
        EventsDto sameEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(ADDRESS_ERROR.getStatusTransactionTableCompliant())
                .eventTimestamp(now));

        Optional<EventsDto> found = CompareUtils.findSameEvent(List.of(sameEvent), newEvent, ADDRESS_ERROR.getStatusTransactionTableCompliant());

        Assertions.assertTrue(found.isPresent());
        Assertions.assertSame(sameEvent, found.get());
    }

    @Test
    void findSameEventDigitalWithGeneratedMessageOnOneEventOnly() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEventWithoutGeneratedMessage = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .eventTimestamp(now);
        EventsDto eventWithGeneratedMessage = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now));

        Optional<EventsDto> found = CompareUtils.findSameEvent(List.of(eventWithGeneratedMessage), newEventWithoutGeneratedMessage, SENT.getStatusTransactionTableCompliant());

        Assertions.assertTrue(found.isEmpty());
    }

    @Test
    void isSameEventDigitalWithoutGeneratedMessageOnBothEvents_false() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEvent = new DigitalProgressStatusDto()
                .status(ADDRESS_ERROR.getStatusTransactionTableCompliant())
                .eventTimestamp(now);
        EventsDto lastEvent = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(ADDRESS_ERROR.getStatusTransactionTableCompliant())
                .eventTimestamp(now));

        Assertions.assertFalse(CompareUtils.isSameEvent(List.of(lastEvent), newEvent, ADDRESS_ERROR.getStatusTransactionTableCompliant()));
    }

    @Test
    void isSameEventDigitalWithGeneratedMessageOnLastEventOnly_false() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEventWithoutGeneratedMessage = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .eventTimestamp(now);
        EventsDto lastEventWithGeneratedMessage = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now));

        Assertions.assertFalse(CompareUtils.isSameEvent(List.of(lastEventWithGeneratedMessage), newEventWithoutGeneratedMessage, SENT.getStatusTransactionTableCompliant()));
    }

    @Test
    void isSameEventDigitalWithGeneratedMessageOnNewEventOnly_false() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        DigitalProgressStatusDto newEventWithGeneratedMessage = new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .generatedMessage(new GeneratedMessageDto().id("id").system("system"))
                .eventTimestamp(now);
        EventsDto lastEventWithoutGeneratedMessage = new EventsDto().digProgrStatus(new DigitalProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .eventTimestamp(now));

        Assertions.assertFalse(CompareUtils.isSameEvent(List.of(lastEventWithoutGeneratedMessage), newEventWithGeneratedMessage, SENT.getStatusTransactionTableCompliant()));
    }

    @Test
    void isSameEventPaperOk() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .statusDateTime(now);

        boolean isSameEvent = CompareUtils.isSameEvent(paperProgressStatusDto, paperProgressStatusDto, SENT.getStatusTransactionTableCompliant());
        Assertions.assertTrue(isSameEvent);
    }

    @Test
    void isSameEventConsolidatoreOkEvenWithDifferentCourier() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        String id = "id";
        String uri = "uri";
        String documentType = "documentType";
        String sha256 = "sha256";

        AttachmentsProgressEventDto attachments = new AttachmentsProgressEventDto()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256);

        ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner consAttachments = new ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256);

        String name = "name";
        String nameRow2 = "nameRow2";
        String city = "city";
        String city2 = "city2";
        String country = "country";
        String address = "address";
        String addressRow2 = "addressRow2";
        String cap = "cap";
        String pr = "pr";

        DiscoveredAddressDto discoveredAddress = new DiscoveredAddressDto()
                .name(name)
                .nameRow2(nameRow2)
                .city(city)
                .city2(city2)
                .country(country)
                .address(address)
                .addressRow2(addressRow2)
                .cap(cap)
                .pr(pr);

        ConsolidatoreIngressPaperProgressStatusEventDiscoveredAddress consDiscoveredAddress = new ConsolidatoreIngressPaperProgressStatusEventDiscoveredAddress()
                .name(name)
                .nameRow2(nameRow2)
                .city(city)
                .city2(city2)
                .country(country)
                .address(address)
                .addressRow2(addressRow2)
                .cap(cap)
                .pr(pr);

        String statusCode = "P000";
        String statusDescription = "desc";
        String registeredLetterCode = "code";
        String productType = "type";
        String iun = "iun";
        String deliveryFailureCause = "cause";
        String courier = "recapitista";

        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .deliveryFailureCause(deliveryFailureCause)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(attachments))
                .discoveredAddress(discoveredAddress)
                .courier(courier+"1");

        ConsolidatoreIngressPaperProgressStatusEvent consEvent = new ConsolidatoreIngressPaperProgressStatusEvent()
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .deliveryFailureCause(deliveryFailureCause)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(consAttachments))
                .discoveredAddress(consDiscoveredAddress)
                .courier(courier+"2");

        boolean isSameEvent = CompareUtils.isSameEvent(paperProgressStatusDto, consEvent);
        Assertions.assertTrue(isSameEvent);
    }

    @Test
    void isSameEventConsolidatoreOkWithSameSourceTypeAndOriginType() {
        Assertions.assertTrue(compareWithAttachmentTypes("SCANNED", "DUPLICATED", "SCANNED", "DUPLICATED"));
    }

    @Test
    void isSameEventConsolidatoreOkWithNullSourceTypeAndOriginType() {
        Assertions.assertTrue(compareWithAttachmentTypes(null, null, null, null));
    }

    @Test
    void isSameEventConsolidatoreKoWithDifferentSourceType() {
        Assertions.assertFalse(compareWithAttachmentTypes("SCANNED", "ORIGINAL", "DIGITAL", "ORIGINAL"));
    }

    @Test
    void isSameEventConsolidatoreKoWithDifferentOriginType() {
        Assertions.assertFalse(compareWithAttachmentTypes("DIGITAL", "ORIGINAL", "DIGITAL", "DUPLICATED"));
    }

    @Test
    void isSameEventConsolidatoreKoWithSourceTypeValorizedOnlyOnTheNewEvent() {
        Assertions.assertFalse(compareWithAttachmentTypes(null, null, "SCANNED", "ORIGINAL"));
    }

    private boolean compareWithAttachmentTypes(String dtoSourceType, String dtoOriginType, String consSourceType, String consOriginType) {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        String id = "id";
        String uri = "uri";
        String documentType = "documentType";
        String sha256 = "sha256";

        AttachmentsProgressEventDto attachments = new AttachmentsProgressEventDto()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256)
                .sourceType(dtoSourceType)
                .originType(dtoOriginType);

        ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner consAttachments = new ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256)
                .sourceType(consSourceType)
                .originType(consOriginType);

        String statusCode = "P000";
        String statusDescription = "desc";
        String registeredLetterCode = "code";
        String productType = "type";
        String iun = "iun";

        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(attachments));

        ConsolidatoreIngressPaperProgressStatusEvent consEvent = new ConsolidatoreIngressPaperProgressStatusEvent()
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(consAttachments));

        return CompareUtils.isSameEvent(paperProgressStatusDto, consEvent);
    }

    @Test
    void isSameEventConsolidatoreKoWithDifferentPrinter() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        String id = "id";
        String uri = "uri";
        String documentType = "documentType";
        String sha256 = "sha256";

        AttachmentsProgressEventDto attachments = new AttachmentsProgressEventDto()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256);

        ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner consAttachments = new ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256);

        String name = "name";
        String nameRow2 = "nameRow2";
        String city = "city";
        String city2 = "city2";
        String country = "country";
        String address = "address";
        String addressRow2 = "addressRow2";
        String cap = "cap";
        String pr = "pr";

        DiscoveredAddressDto discoveredAddress = new DiscoveredAddressDto()
                .name(name)
                .nameRow2(nameRow2)
                .city(city)
                .city2(city2)
                .country(country)
                .address(address)
                .addressRow2(addressRow2)
                .cap(cap)
                .pr(pr);

        ConsolidatoreIngressPaperProgressStatusEventDiscoveredAddress consDiscoveredAddress = new ConsolidatoreIngressPaperProgressStatusEventDiscoveredAddress()
                .name(name)
                .nameRow2(nameRow2)
                .city(city)
                .city2(city2)
                .country(country)
                .address(address)
                .addressRow2(addressRow2)
                .cap(cap)
                .pr(pr);

        String statusCode = "P000";
        String statusDescription = "desc";
        String registeredLetterCode = "code";
        String productType = "type";
        String iun = "iun";
        String deliveryFailureCause = "cause";
        String courier = "recapitista";
        String printer = "printer";

        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .deliveryFailureCause(deliveryFailureCause)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(attachments))
                .discoveredAddress(discoveredAddress)
                .courier(courier)
                .printer(printer+"1");

        ConsolidatoreIngressPaperProgressStatusEvent consEvent = new ConsolidatoreIngressPaperProgressStatusEvent()
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .deliveryFailureCause(deliveryFailureCause)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(consAttachments))
                .discoveredAddress(consDiscoveredAddress)
                .courier(courier)
                .printer(printer+"2");

        boolean isSameEvent = CompareUtils.isSameEvent(paperProgressStatusDto, consEvent);
        Assertions.assertFalse(isSameEvent);
    }

    @Test
    void isSameEventConsolidatoreKoWithDifferentDu() {
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        String id = "id";
        String uri = "uri";
        String documentType = "documentType";
        String sha256 = "sha256";

        AttachmentsProgressEventDto attachments = new AttachmentsProgressEventDto()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256);

        ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner consAttachments = new ConsolidatoreIngressPaperProgressStatusEventAttachmentsInner()
                .id(id)
                .date(now)
                .uri(uri)
                .documentType(documentType)
                .sha256(sha256);

        String name = "name";
        String nameRow2 = "nameRow2";
        String city = "city";
        String city2 = "city2";
        String country = "country";
        String address = "address";
        String addressRow2 = "addressRow2";
        String cap = "cap";
        String pr = "pr";

        DiscoveredAddressDto discoveredAddress = new DiscoveredAddressDto()
                .name(name)
                .nameRow2(nameRow2)
                .city(city)
                .city2(city2)
                .country(country)
                .address(address)
                .addressRow2(addressRow2)
                .cap(cap)
                .pr(pr);

        ConsolidatoreIngressPaperProgressStatusEventDiscoveredAddress consDiscoveredAddress = new ConsolidatoreIngressPaperProgressStatusEventDiscoveredAddress()
                .name(name)
                .nameRow2(nameRow2)
                .city(city)
                .city2(city2)
                .country(country)
                .address(address)
                .addressRow2(addressRow2)
                .cap(cap)
                .pr(pr);

        String statusCode = "P000";
        String statusDescription = "desc";
        String registeredLetterCode = "code";
        String productType = "type";
        String iun = "iun";
        String deliveryFailureCause = "cause";
        String courier = "recapitista";
        String du = "du";

        PaperProgressStatusDto paperProgressStatusDto = new PaperProgressStatusDto()
                .status(SENT.getStatusTransactionTableCompliant())
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .deliveryFailureCause(deliveryFailureCause)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(attachments))
                .discoveredAddress(discoveredAddress)
                .courier(courier)
                .du(du+"1");

        ConsolidatoreIngressPaperProgressStatusEvent consEvent = new ConsolidatoreIngressPaperProgressStatusEvent()
                .statusDateTime(now)
                .registeredLetterCode(registeredLetterCode)
                .productType(productType)
                .iun(iun)
                .deliveryFailureCause(deliveryFailureCause)
                .statusCode(statusCode)
                .statusDescription(statusDescription)
                .attachments(List.of(consAttachments))
                .discoveredAddress(consDiscoveredAddress)
                .courier(courier)
                .du(du+"2");

        boolean isSameEvent = CompareUtils.isSameEvent(paperProgressStatusDto, consEvent);
        Assertions.assertFalse(isSameEvent);
    }

}
