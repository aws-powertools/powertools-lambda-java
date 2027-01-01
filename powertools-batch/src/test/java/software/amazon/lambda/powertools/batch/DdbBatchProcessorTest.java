/*
 * Copyright 2023 Amazon.com, Inc. or its affiliates.
 * Licensed under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *     http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package software.amazon.lambda.powertools.batch;

import static org.assertj.core.api.Assertions.assertThat;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.events.DynamodbEvent;
import com.amazonaws.services.lambda.runtime.events.StreamsEventResponse;
import com.amazonaws.services.lambda.runtime.events.models.dynamodb.StreamRecord;
import com.amazonaws.services.lambda.runtime.tests.annotations.Event;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.mockito.Mock;
import software.amazon.lambda.powertools.batch.handler.BatchMessageHandler;
import software.amazon.lambda.powertools.batch.testutils.BatchMessageHandlerTestUtils;

class DdbBatchProcessorTest {

    @Mock
    private Context context;

    private final List<String> threadList = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    public void clear() {
        threadList.clear();
    }

    private void processMessageSucceeds(DynamodbEvent.DynamodbStreamRecord record, Context context) {
        // Great success
        // Printing to satisfy pmd_analyse
        System.out.println("Great success, record: " + record + ", context: " + context);
    }

    private void processMessageFailsForFixedMessage(DynamodbEvent.DynamodbStreamRecord record, Context context) {
        if (record.getDynamodb().getSequenceNumber().equals("4421584500000000017450439091")) {
            throw new RuntimeException("fake exception");
        }
    }

    private void processMessageInParallelSucceeds(DynamodbEvent.DynamodbStreamRecord record, Context context) {
        String thread = Thread.currentThread().getName();
        if (!threadList.contains(thread)) {
            threadList.add(thread);
        }
        try {
            Thread.sleep(500); // simulate some processing
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    private void processMessageInParallelFailsForFixedMessage(DynamodbEvent.DynamodbStreamRecord record, Context context) {
        String thread = Thread.currentThread().getName();
        if (!threadList.contains(thread)) {
            threadList.add(thread);
        }
        try {
            Thread.sleep(500); // simulate some processing
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        if (record.getDynamodb().getSequenceNumber().equals("4421584500000000017450439091")) {
            throw new RuntimeException("fake exception");
        }
    }

    private StreamsEventResponse testParallelBatchExecution(DynamodbEvent event,
                                                            BiConsumer<DynamodbEvent.DynamodbStreamRecord, Context> messageHandler,
                                                            Executor executor) {
        return testParallelBatchExecution(event, messageHandler, null, executor);
    }

    private StreamsEventResponse testParallelBatchExecution(DynamodbEvent event,
                                                            BiConsumer<DynamodbEvent.DynamodbStreamRecord, Context> messageHandler,
                                                            BiConsumer<DynamodbEvent.DynamodbStreamRecord, Throwable> failureHandler,
                                                            Executor executor) {
        // Arrange
        BatchMessageHandler<DynamodbEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withDynamoDbBatchHandler()
                .withFailureHandler(failureHandler)
                .buildWithRawMessageHandler(messageHandler);

        // Act
        StreamsEventResponse dynamodbBatchResponse;
        if (executor == null) {
            dynamodbBatchResponse = handler.processBatchInParallel(event, context);
        } else {
            dynamodbBatchResponse = handler.processBatchInParallel(event, context, executor);
        }

        return dynamodbBatchResponse;
    }

    @ParameterizedTest
    @Event(value = "dynamo_event.json", type = DynamodbEvent.class)
    void batchProcessingSucceedsAndReturns(DynamodbEvent event) {
        // Arrange
        BatchMessageHandler<DynamodbEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withDynamoDbBatchHandler()
                .buildWithRawMessageHandler(this::processMessageSucceeds);

        // Act
        StreamsEventResponse dynamodbBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).isEmpty();
    }

    @ParameterizedTest
    @Event(value = "dynamo_event_big.json", type = DynamodbEvent.class)
    void parallelBatchProcessingSucceedsAndReturns(DynamodbEvent event) {
        StreamsEventResponse dynamodbBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelSucceeds, null);

        // Assert
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).isEmpty();
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "dynamo_event.json", type = DynamodbEvent.class)
    void shouldAddMessageToBatchFailure_whenException_withMessage(DynamodbEvent event) {
        // Arrange
        BatchMessageHandler<DynamodbEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withDynamoDbBatchHandler()
                .buildWithRawMessageHandler(this::processMessageFailsForFixedMessage);

        // Act
        StreamsEventResponse dynamodbBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = dynamodbBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo("4421584500000000017450439091");
    }

    @ParameterizedTest
    @Event(value = "dynamo_event_big.json", type = DynamodbEvent.class)
    void parallelBatchProcessing_shouldAddMessageToBatchFailure_whenException_withMessage(DynamodbEvent event) {
        StreamsEventResponse dynamodbBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelFailsForFixedMessage, null);

        // Assert
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = dynamodbBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo("4421584500000000017450439091");
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "dynamo_event.json", type = DynamodbEvent.class)
    void parallelBatchProcessingReturnsOnlyFailedSequenceNumbersInRecordOrder(DynamodbEvent event) {
        List<String> failedSequences = List.of(
                event.getRecords().get(0).getDynamodb().getSequenceNumber(),
                event.getRecords().get(2).getDynamodb().getSequenceNumber());
        BiConsumer<DynamodbEvent.DynamodbStreamRecord, Context> messageHandler = (eventRecord, ctx) -> {
            if (failedSequences.contains(eventRecord.getDynamodb().getSequenceNumber())) {
                throw new IllegalStateException("Failed record");
            }
        };

        assertThat(testParallelBatchExecution(event, messageHandler, null).getBatchItemFailures())
                .extracting(StreamsEventResponse.BatchItemFailure::getItemIdentifier)
                .containsExactlyElementsOf(failedSequences);
        assertThat(testParallelBatchExecution(event, messageHandler, Runnable::run).getBatchItemFailures())
                .extracting(StreamsEventResponse.BatchItemFailure::getItemIdentifier)
                .containsExactlyElementsOf(failedSequences);
    }

    @ParameterizedTest
    @Event(value = "dynamo_event.json", type = DynamodbEvent.class)
    void failingFailureHandlerShouldntFailBatch(DynamodbEvent event) {
        // Arrange
        AtomicBoolean wasCalledAndFailed = new AtomicBoolean(false);
        BatchMessageHandler<DynamodbEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withDynamoDbBatchHandler()
                .withFailureHandler((m, e) -> {
                    if (m.getDynamodb().getSequenceNumber().equals("4421584500000000017450439091")) {
                        wasCalledAndFailed.set(true);
                        throw new RuntimeException("Success handler throws");
                    }
                })
                .buildWithRawMessageHandler(this::processMessageFailsForFixedMessage);

        // Act
        StreamsEventResponse dynamodbBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(dynamodbBatchResponse).isNotNull();
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).hasSize(1);
        assertThat(wasCalledAndFailed.get()).isTrue();
        StreamsEventResponse.BatchItemFailure batchItemFailure = dynamodbBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo("4421584500000000017450439091");
    }

    @ParameterizedTest
    @Event(value = "dynamo_event.json", type = DynamodbEvent.class)
    void failingSuccessHandlerShouldntFailBatchButShouldFailMessage(DynamodbEvent event) {
        // Arrange
        AtomicBoolean wasCalledAndFailed = new AtomicBoolean(false);
        BatchMessageHandler<DynamodbEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withDynamoDbBatchHandler()
                .withSuccessHandler((e) -> {
                    if (e.getDynamodb().getSequenceNumber().equals("4421584500000000017450439091")) {
                        wasCalledAndFailed.set(true);
                        throw new RuntimeException("Success handler throws");
                    }
                })
                .buildWithRawMessageHandler(this::processMessageSucceeds);

        // Act
        StreamsEventResponse dynamodbBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(dynamodbBatchResponse).isNotNull();
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).hasSize(1);
        assertThat(wasCalledAndFailed.get()).isTrue();
        StreamsEventResponse.BatchItemFailure batchItemFailure = dynamodbBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo("4421584500000000017450439091");
    }

    @ParameterizedTest
    @Event(value = "dynamo_event_big.json", type = DynamodbEvent.class)
    void parallelBatchProcessingWithExecutorSucceedsAndReturns(DynamodbEvent event) {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        StreamsEventResponse dynamodbBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelSucceeds, executor);
        executor.shutdown();

        // Assert
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).isEmpty();
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "dynamo_event_big.json", type = DynamodbEvent.class)
    void parallelBatchProcessingWithExecutor_shouldAddMessageToBatchFailure_whenException_withMessage(DynamodbEvent event) {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        StreamsEventResponse dynamodbBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelFailsForFixedMessage, executor);
        executor.shutdown();

        // Assert
        assertThat(dynamodbBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = dynamodbBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo("4421584500000000017450439091");
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "dynamo_event_big.json", type = DynamodbEvent.class)
    void parallelBatchProcessing_whenCollectingBatchItemFailures_shouldBeThreadSafe(DynamodbEvent event) {
        int nThreads = 8;
        List<String> batchItemFailureIds;
        ExecutorService executor = Executors.newFixedThreadPool(nThreads);
        try {
            StreamsEventResponse dynamodbBatchResponse = testParallelBatchExecution(event, (message, ctx) -> {
                throw new RuntimeException("fake exception");
            }, BatchMessageHandlerTestUtils.spinGateFailureHandler(nThreads, Duration.ofSeconds(5)), executor);
            batchItemFailureIds = dynamodbBatchResponse.getBatchItemFailures().stream().map(
                    StreamsEventResponse.BatchItemFailure::getItemIdentifier).toList();
        } finally {
            executor.shutdown();
        }
        List<String> sequenceNumbers = event.getRecords().stream().map(DynamodbEvent.DynamodbStreamRecord::getDynamodb)
                .map(StreamRecord::getSequenceNumber).toList();
        assertThat(batchItemFailureIds).containsExactlyInAnyOrderElementsOf(sequenceNumbers);
    }

    @ParameterizedTest
    @Event(value = "dynamo_event.json", type = DynamodbEvent.class)
    void parallelBatchProcessingWithExecutorReturnsMutableBatchItemFailures(DynamodbEvent event) {
        // Arrange
        StreamsEventResponse.BatchItemFailure additionalFailure = StreamsEventResponse.BatchItemFailure.builder()
                .withItemIdentifier("additional-failure")
                .build();

        // Act
        StreamsEventResponse responseWithoutFailures = testParallelBatchExecution(event, (eventRecord, ctx) -> {
        }, Runnable::run);
        StreamsEventResponse responseWithFailure = testParallelBatchExecution(event, this::processMessageFailsForFixedMessage, Runnable::run);
        responseWithoutFailures.getBatchItemFailures().add(additionalFailure);
        responseWithFailure.getBatchItemFailures().add(additionalFailure);

        // Assert
        assertThat(responseWithoutFailures.getBatchItemFailures()).containsExactly(additionalFailure);
        assertThat(responseWithFailure.getBatchItemFailures()).hasSize(2).endsWith(additionalFailure);
    }
}
