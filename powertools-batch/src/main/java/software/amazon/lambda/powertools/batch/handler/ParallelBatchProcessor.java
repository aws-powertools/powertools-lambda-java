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

package software.amazon.lambda.powertools.batch.handler;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import software.amazon.lambda.powertools.batch.internal.MultiThreadMDC;
import software.amazon.lambda.powertools.batch.internal.XRayTraceEntityPropagator;

/**
 * Processes records in parallel and collects failures in the original record order.
 */
final class ParallelBatchProcessor {

    private ParallelBatchProcessor() {
    }

    static <T, F> List<F> process(List<T> records, Function<T, Optional<F>> processItem) {
        return collectFailures(records.parallelStream().map(withContext(processItem)));
    }

    static <T, F> List<F> process(List<T> records, Function<T, Optional<F>> processItem, Executor executor) {
        Function<T, Optional<F>> task = withContext(processItem);
        // Submit every record before joining so that a slow record does not block later submissions.
        List<CompletableFuture<Optional<F>>> futures = records.stream()
                .map(eventRecord -> CompletableFuture.supplyAsync(() -> task.apply(eventRecord), executor))
                .toList();

        return collectFailures(futures.stream().map(CompletableFuture::join));
    }

    private static <F> List<F> collectFailures(Stream<Optional<F>> results) {
        // The list must be mutable: ValidationAspect appends SQS and Kinesis validation failures to the response.
        return results.flatMap(Optional::stream).collect(Collectors.toCollection(ArrayList::new));
    }

    private static <T, R> Function<T, R> withContext(Function<T, R> processItem) {
        MultiThreadMDC multiThreadMDC = new MultiThreadMDC();
        Object traceEntity = XRayTraceEntityPropagator.captureTraceEntity();

        return eventRecord -> {
            AtomicReference<R> result = new AtomicReference<>();
            XRayTraceEntityPropagator.runWithEntity(traceEntity, () -> {
                String threadName = Thread.currentThread().getName();
                multiThreadMDC.copyMDCToThread(threadName);
                try {
                    result.set(processItem.apply(eventRecord));
                } finally {
                    multiThreadMDC.removeThread(threadName);
                }
            });
            return result.get();
        };
    }
}
