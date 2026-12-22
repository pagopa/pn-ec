package it.pagopa.pn.ec.notificationtracker.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.pagopa.pn.ec.configurationproperties.PnEcConfig;
import it.pagopa.pn.ec.notificationtracker.service.impl.PutEventsImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import reactor.test.StepVerifier;
import software.amazon.awssdk.services.eventbridge.EventBridgeAsyncClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResultEntry;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PutEventsImplTest {

    private static final String PROCESS_ID = "PEC";
    private static final String DETAIL_TYPE = "ExternalChannelOutcomeEvent";
    private static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration VIRTUAL_AWAIT = Duration.ofMinutes(5);

    @Mock
    private EventBridgeAsyncClient eventBridgeAsyncClient;
    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    private PnEcConfig pnEcConfig;

    private PutEventsImpl putEvents;

    @BeforeEach
    void setUp() {
        when(pnEcConfig.getNotificationTracker().getEventBridge().getNotificationsBusName()).thenReturn("bus");
        putEvents = new PutEventsImpl(eventBridgeAsyncClient, new ObjectMapper(), pnEcConfig);
    }

    private PutEventsResponse response(int failedEntryCount) {
        PutEventsResultEntry.Builder entry = PutEventsResultEntry.builder();
        if (failedEntryCount > 0) {
            entry.errorCode("InternalFailure").errorMessage("entry rejected");
        } else {
            entry.eventId("eventId");
        }
        return PutEventsResponse.builder().failedEntryCount(failedEntryCount).entries(entry.build()).build();
    }

    private void mockClientCalls(CompletableFuture<PutEventsResponse>... futures) {
        var stubbing = when(eventBridgeAsyncClient.putEvents(ArgumentMatchers.<Consumer<PutEventsRequest.Builder>>any()));
        for (CompletableFuture<PutEventsResponse> future : futures) {
            stubbing = stubbing.thenReturn(future);
        }
    }

    @Test
    void putEventExternal_noFailedEntry_succeedsWithSingleCall() {
        mockClientCalls(CompletableFuture.completedFuture(response(0)));

        StepVerifier.withVirtualTime(() -> putEvents.putEventExternal("payload", PROCESS_ID, DETAIL_TYPE))
                    .expectSubscription()
                    .thenAwait(VIRTUAL_AWAIT)
                    .expectNextMatches(result -> result.failedEntryCount() == 0)
                    .expectComplete()
                    .verify(VERIFY_TIMEOUT);

        verify(eventBridgeAsyncClient, times(1)).putEvents(ArgumentMatchers.<Consumer<PutEventsRequest.Builder>>any());
    }

    @Test
    void putEventExternal_failedEntryThenSuccess_retriesAndSucceeds() {
        mockClientCalls(CompletableFuture.completedFuture(response(1)), CompletableFuture.completedFuture(response(0)));

        StepVerifier.withVirtualTime(() -> putEvents.putEventExternal("payload", PROCESS_ID, DETAIL_TYPE))
                    .expectSubscription()
                    .thenAwait(VIRTUAL_AWAIT)
                    .expectNextMatches(result -> result.failedEntryCount() == 0)
                    .expectComplete()
                    .verify(VERIFY_TIMEOUT);

        verify(eventBridgeAsyncClient, times(2)).putEvents(ArgumentMatchers.<Consumer<PutEventsRequest.Builder>>any());
    }

    @Test
    void putEventExternal_persistentFailedEntry_errorAfterRetries() {
        mockClientCalls(CompletableFuture.completedFuture(response(1)));

        StepVerifier.withVirtualTime(() -> putEvents.putEventExternal("payload", PROCESS_ID, DETAIL_TYPE))
                    .expectSubscription()
                    .thenAwait(VIRTUAL_AWAIT)
                    .expectError()
                    .verify(VERIFY_TIMEOUT);

        verify(eventBridgeAsyncClient, times(4)).putEvents(ArgumentMatchers.<Consumer<PutEventsRequest.Builder>>any());
    }

    @Test
    void putEventExternal_persistentClientException_errorAfterRetries() {
        when(eventBridgeAsyncClient.putEvents(ArgumentMatchers.<Consumer<PutEventsRequest.Builder>>any()))
                .thenAnswer(invocation -> CompletableFuture.failedFuture(new RuntimeException("client error")));

        StepVerifier.withVirtualTime(() -> putEvents.putEventExternal("payload", PROCESS_ID, DETAIL_TYPE))
                    .expectSubscription()
                    .thenAwait(VIRTUAL_AWAIT)
                    .expectError()
                    .verify(VERIFY_TIMEOUT);

        verify(eventBridgeAsyncClient, times(4)).putEvents(ArgumentMatchers.<Consumer<PutEventsRequest.Builder>>any());
    }
}
