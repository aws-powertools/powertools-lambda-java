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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.events.KinesisEvent;
import com.amazonaws.services.lambda.runtime.events.StreamsEventResponse;
import com.amazonaws.services.lambda.runtime.tests.annotations.Event;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.mockito.Mock;
import software.amazon.lambda.powertools.batch.handler.BatchMessageHandler;
import software.amazon.lambda.powertools.batch.model.Product;
import software.amazon.lambda.powertools.batch.testutils.BatchMessageHandlerTestUtils;

class KinesisBatchProcessorTest {

    @Mock
    private Context context;

    private final List<String> threadList = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    public void clear() {
        threadList.clear();
    }

    private void processMessageSucceeds(KinesisEvent.KinesisEventRecord record, Context context) {
        // Great success
    }

    private void processMessageFailsForFixedMessage(KinesisEvent.KinesisEventRecord record, Context context) {
        if (record.getKinesis().getSequenceNumber()
                .equals("49545115243490985018280067714973144582180062593244200961")) {
            throw new RuntimeException("fake exception");
        }
    }

    private void processMessageInParallelSucceeds(KinesisEvent.KinesisEventRecord record, Context context) {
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

    private void processMessageInParallelFailsForFixedMessage(KinesisEvent.KinesisEventRecord record, Context context) {
        String thread = Thread.currentThread().getName();
        if (!threadList.contains(thread)) {
            threadList.add(thread);
        }
        try {
            Thread.sleep(500); // simulate some processing
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        if (record.getKinesis().getSequenceNumber()
                .equals("49545115243490985018280067714973144582180062593244200961")) {
            throw new RuntimeException("fake exception");
        }
    }

    private StreamsEventResponse testParallelBatchExecution(KinesisEvent event,
                                                            BiConsumer<KinesisEvent.KinesisEventRecord, Context> messageHandler,
                                                            Executor executor) {
        return testParallelBatchExecution(event, messageHandler, null, executor);
    }

    private StreamsEventResponse testParallelBatchExecution(KinesisEvent event,
                                                            BiConsumer<KinesisEvent.KinesisEventRecord, Context> messageHandler,
                                                            BiConsumer<KinesisEvent.KinesisEventRecord, Throwable> failureHandler,
                                                            Executor executor) {
        // Arrange
        BatchMessageHandler<KinesisEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withKinesisBatchHandler()
                .withFailureHandler(failureHandler)
                .buildWithRawMessageHandler(messageHandler);

        // Act
        StreamsEventResponse kinesisBatchResponse;
        if (executor == null) {
            kinesisBatchResponse = handler.processBatchInParallel(event, context);
        } else {
            kinesisBatchResponse = handler.processBatchInParallel(event, context, executor);
        }

        return kinesisBatchResponse;
    }

    // A handler that throws an exception for _one_ of the deserialized products in the same messages
    public void processMessageFailsForFixedProduct(Product product, Context context) {
        if (product.getId() == 1234) {
            throw new RuntimeException("fake exception");
        }
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void batchProcessingSucceedsAndReturns(KinesisEvent event) {
        // Arrange
        BatchMessageHandler<KinesisEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withKinesisBatchHandler()
                .buildWithRawMessageHandler(this::processMessageSucceeds);

        // Act
        StreamsEventResponse kinesisBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).isEmpty();
    }

    @ParameterizedTest
    @Event(value = "kinesis_event_big.json", type = KinesisEvent.class)
    void batchProcessingInParallelSucceedsAndReturns(KinesisEvent event) {
        StreamsEventResponse kinesisBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelSucceeds, null);

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).isEmpty();
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void shouldAddMessageToBatchFailure_whenException_withMessage(KinesisEvent event) {
        // Arrange
        BatchMessageHandler<KinesisEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withKinesisBatchHandler()
                .buildWithRawMessageHandler(this::processMessageFailsForFixedMessage);

        // Act
        StreamsEventResponse kinesisBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = kinesisBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo(
                "49545115243490985018280067714973144582180062593244200961");
    }

    @ParameterizedTest
    @Event(value = "kinesis_event_big.json", type = KinesisEvent.class)
    void batchProcessingInParallel_shouldAddMessageToBatchFailure_whenException_withMessage(KinesisEvent event) {
        StreamsEventResponse kinesisBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelFailsForFixedMessage, null);

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = kinesisBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo(
                "49545115243490985018280067714973144582180062593244200961");
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void shouldAddMessageToBatchFailure_whenException_withProduct(KinesisEvent event) {
        // Arrange
        BatchMessageHandler<KinesisEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withKinesisBatchHandler()
                .buildWithMessageHandler(this::processMessageFailsForFixedProduct, Product.class);

        // Act
        StreamsEventResponse kinesisBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = kinesisBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo(
                "49545115243490985018280067714973144582180062593244200961");
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void failingFailureHandlerShouldntFailBatch(KinesisEvent event) {
        // Arrange
        AtomicBoolean wasCalled = new AtomicBoolean(false);
        BatchMessageHandler<KinesisEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withKinesisBatchHandler()
                .withFailureHandler((e, ex) -> {
                    wasCalled.set(true);
                    throw new RuntimeException("Well, this doesn't look great");
                })
                .buildWithMessageHandler(this::processMessageFailsForFixedProduct, Product.class);

        // Act
        StreamsEventResponse kinesisBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(kinesisBatchResponse).isNotNull();
        assertThat(kinesisBatchResponse.getBatchItemFailures()).hasSize(1);
        assertThat(wasCalled.get()).isTrue();
        StreamsEventResponse.BatchItemFailure batchItemFailure = kinesisBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo(
                "49545115243490985018280067714973144582180062593244200961");
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void failingSuccessHandlerShouldntFailBatchButShouldFailMessage(KinesisEvent event) {
        // Arrange
        AtomicBoolean wasCalledAndFailed = new AtomicBoolean(false);
        BatchMessageHandler<KinesisEvent, StreamsEventResponse> handler = new BatchMessageHandlerBuilder()
                .withKinesisBatchHandler()
                .withSuccessHandler((e) -> {
                    if (e.getKinesis().getSequenceNumber()
                            .equals("49545115243490985018280067714973144582180062593244200961")) {
                        wasCalledAndFailed.set(true);
                        throw new RuntimeException("Success handler throws");
                    }
                })
                .buildWithRawMessageHandler(this::processMessageSucceeds);

        // Act
        StreamsEventResponse kinesisBatchResponse = handler.processBatch(event, context);

        // Assert
        assertThat(kinesisBatchResponse).isNotNull();
        assertThat(kinesisBatchResponse.getBatchItemFailures()).hasSize(1);
        assertThat(wasCalledAndFailed.get()).isTrue();
        StreamsEventResponse.BatchItemFailure batchItemFailure = kinesisBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo(
                "49545115243490985018280067714973144582180062593244200961");
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void parallelBatchProcessingPropagatesExecutorRejection(KinesisEvent event) {
        RejectedExecutionException rejection = new RejectedExecutionException("Executor saturated");
        Executor executor = task -> {
            throw rejection;
        };

        assertThatThrownBy(() -> testParallelBatchExecution(event, this::processMessageSucceeds, executor))
                .isSameAs(rejection);
    }

    @ParameterizedTest
    @Event(value = "kinesis_event_big.json", type = KinesisEvent.class)
    void batchProcessingInParallelWithExecutorSucceedsAndReturns(KinesisEvent event) {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        StreamsEventResponse kinesisBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelSucceeds, executor);
        executor.shutdown();

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).isEmpty();
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "kinesis_event_big.json", type = KinesisEvent.class)
    void batchProcessingInParallelWithExecutor_shouldAddMessageToBatchFailure_whenException_withMessage(KinesisEvent event) {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        StreamsEventResponse kinesisBatchResponse = testParallelBatchExecution(event, this::processMessageInParallelFailsForFixedMessage, executor);
        executor.shutdown();

        // Assert
        assertThat(kinesisBatchResponse.getBatchItemFailures()).hasSize(1);
        StreamsEventResponse.BatchItemFailure batchItemFailure = kinesisBatchResponse.getBatchItemFailures().get(0);
        assertThat(batchItemFailure.getItemIdentifier()).isEqualTo(
                "49545115243490985018280067714973144582180062593244200961");
        assertThat(threadList).hasSizeGreaterThan(1);
    }

    @ParameterizedTest
    @Event(value = "kinesis_event_big.json", type = KinesisEvent.class)
    void parallelBatchProcessing_whenCollectingBatchItemFailures_shouldBeThreadSafe(KinesisEvent event) {
        int nThreads = 8;
        List<String> batchItemFailureIds;
        ExecutorService executor = Executors.newFixedThreadPool(nThreads);
        try {
            StreamsEventResponse kinesisBatchResponse = testParallelBatchExecution(event, (message, ctx) -> {
                throw new RuntimeException("fake exception");
            }, BatchMessageHandlerTestUtils.spinGateFailureHandler(nThreads, Duration.ofSeconds(5)), executor);
            batchItemFailureIds = kinesisBatchResponse.getBatchItemFailures().stream().map(
                    StreamsEventResponse.BatchItemFailure::getItemIdentifier).toList();
        } finally {
            executor.shutdown();
        }
        List<String> sequenceNumbers = event.getRecords().stream().map(KinesisEvent.KinesisEventRecord::getKinesis).map(
                KinesisEvent.Record::getSequenceNumber).toList();
        assertThat(batchItemFailureIds).containsExactlyInAnyOrderElementsOf(sequenceNumbers);
    }

    @ParameterizedTest
    @Event(value = "kinesis_event.json", type = KinesisEvent.class)
    void parallelBatchProcessingWithExecutorReturnsMutableBatchItemFailures(KinesisEvent event) {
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
