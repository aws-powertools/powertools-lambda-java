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

package software.amazon.lambda.powertools.metrics.internal;

import static software.amazon.lambda.powertools.common.internal.LambdaHandlerProcessor.isColdStart;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.amazonaws.services.lambda.runtime.Context;

import software.amazon.cloudwatchlogs.emf.environment.EnvironmentProvider;
import software.amazon.cloudwatchlogs.emf.model.DimensionSet;
import software.amazon.cloudwatchlogs.emf.model.MetricsContext;
import software.amazon.cloudwatchlogs.emf.model.StorageResolution;
import software.amazon.cloudwatchlogs.emf.model.Unit;
import software.amazon.lambda.powertools.metrics.Metrics;
import software.amazon.lambda.powertools.metrics.model.MetricResolution;
import software.amazon.lambda.powertools.metrics.model.MetricUnit;

/**
 * Implementation of Metrics that uses the EMF library. Proxies Metrics interface calls to underlying
 * library {@link software.amazon.cloudwatchlogs.emf.logger.MetricsLogger}.
 */
public class EmfMetricsLogger implements Metrics {
    private static final Logger LOGGER = LoggerFactory.getLogger(EmfMetricsLogger.class);
    private static final String COLD_START_METRIC = "ColdStart";
    private static final String METRICS_DISABLED_ENV_VAR = "POWERTOOLS_METRICS_DISABLED";
    private static final String WARN_ON_DIMENSION_OVERWRITE_ENV_VAR =
            "POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE";

    private final software.amazon.cloudwatchlogs.emf.logger.MetricsLogger emfLogger;
    private final EnvironmentProvider environmentProvider;
    private final Map<String, String> dimensionValues;
    private final AtomicBoolean raiseOnEmptyMetrics = new AtomicBoolean(false);
    private String namespace;
    private Map<String, String> defaultDimensions = new HashMap<>();
    private final Map<String, Object> properties = new HashMap<>();
    private final AtomicBoolean hasMetrics = new AtomicBoolean(false);

    public EmfMetricsLogger(EnvironmentProvider environmentProvider, MetricsContext metricsContext) {
        this.emfLogger = new software.amazon.cloudwatchlogs.emf.logger.MetricsLogger(environmentProvider,
                metricsContext);
        this.environmentProvider = environmentProvider;
        this.dimensionValues = "true".equalsIgnoreCase(System.getenv(WARN_ON_DIMENSION_OVERWRITE_ENV_VAR))
                ? new HashMap<>() : null;
        if (dimensionValues != null) {
            metricsContext.getDimensions().forEach(dimensions -> rememberDimensions(dimensions, false));
        }
    }

    @Override
    public void addMetric(String key, double value, MetricUnit unit, MetricResolution resolution) {
        StorageResolution storageResolution = resolution == MetricResolution.HIGH ? StorageResolution.HIGH
                : StorageResolution.STANDARD;
        emfLogger.putMetric(key, value, convertUnit(unit), storageResolution);
        hasMetrics.set(true);
    }

    @Override
    public void addDimension(software.amazon.lambda.powertools.metrics.model.DimensionSet dimensionSet) {
        if (dimensionSet == null) {
            throw new IllegalArgumentException("DimensionSet cannot be null");
        }

        DimensionSet emfDimensionSet = new DimensionSet();
        dimensionSet.getDimensions().forEach((key, val) -> {
            try {
                emfDimensionSet.addDimension(key, val);
            } catch (Exception e) {
                // Ignore dimension errors
            }
        });

        emfLogger.putDimensions(emfDimensionSet);
        rememberDimensions(emfDimensionSet, true);
    }

    @Override
    public void addMetadata(String key, Object value) {
        emfLogger.putProperty(key, value);
        properties.put(key, value);
    }

    @Override
    public void setDefaultDimensions(software.amazon.lambda.powertools.metrics.model.DimensionSet dimensionSet) {
        if (dimensionSet == null) {
            throw new IllegalArgumentException("DimensionSet cannot be null");
        }

        DimensionSet emfDimensionSet = new DimensionSet();
        Map<String, String> dimensions = dimensionSet.getDimensions();
        dimensions.forEach((key, value) -> {
            try {
                emfDimensionSet.addDimension(key, value);
            } catch (Exception e) {
                // Ignore dimension errors
            }
        });
        emfLogger.setDimensions(emfDimensionSet);
        // Store a copy of the default dimensions
        this.defaultDimensions = new LinkedHashMap<>(dimensions);
        if (dimensionValues != null) {
            dimensionValues.clear();
            rememberDimensions(emfDimensionSet, false);
        }
    }

    @Override
    public software.amazon.lambda.powertools.metrics.model.DimensionSet getDefaultDimensions() {
        return software.amazon.lambda.powertools.metrics.model.DimensionSet.of(defaultDimensions);
    }

    @Override
    public void setNamespace(String namespace) {
        Validator.validateNamespace(namespace);

        this.namespace = namespace;
        try {
            emfLogger.setNamespace(namespace);
        } catch (Exception e) {
            LOGGER.error("Namespace cannot be set due to an error in EMF", e);
        }
    }

    @Override
    public void setRaiseOnEmptyMetrics(boolean raiseOnEmptyMetrics) {
        this.raiseOnEmptyMetrics.set(raiseOnEmptyMetrics);
    }

    @Override
    public void setTimestamp(Instant timestamp) {
        Validator.validateTimestamp(timestamp);

        emfLogger.setTimestamp(timestamp);
    }

    @Override
    public void clearDefaultDimensions() {
        emfLogger.resetDimensions(false);
        defaultDimensions.clear();
        if (dimensionValues != null) {
            dimensionValues.clear();
        }
    }

    @Override
    public void flush() {
        if (isMetricsDisabled()) {
            LOGGER.debug("Metrics are disabled, skipping flush");
            return;
        }

        Validator.validateNamespace(namespace);

        if (!hasMetrics.get()) {
            if (raiseOnEmptyMetrics.get()) {
                throw new IllegalStateException("No metrics were emitted");
            } else {
                LOGGER.warn("No metrics were emitted");
            }
        } else {
            emfLogger.flush();

            // Clear custom dimensions after flush while preserving default dimensions
            clearCustomDimensions();
        }
    }

    private void clearCustomDimensions() {
        // Reset all dimensions in the EMF logger
        emfLogger.resetDimensions(false);
        if (dimensionValues != null) {
            dimensionValues.clear();
        }

        // Re-apply default dimensions if they exist
        if (!defaultDimensions.isEmpty()) {
            DimensionSet emfDimensionSet = new DimensionSet();
            defaultDimensions.forEach((key, value) -> {
                try {
                    emfDimensionSet.addDimension(key, value);
                } catch (Exception e) {
                    // Ignore dimension errors
                }
            });
            emfLogger.setDimensions(emfDimensionSet);
            rememberDimensions(emfDimensionSet, false);
        }
    }

    private void rememberDimensions(DimensionSet dimensions, boolean warnOnOverwrite) {
        if (dimensionValues == null) {
            return;
        }
        // EMF replaces sets with identical keys and flattens overlapping sets in insertion order.
        // Track only accepted dimensions, after updating EMF, without changing its dimension sets.
        for (String key : dimensions.getDimensionKeys()) {
            String value = dimensions.getDimensionValue(key);
            String previousValue = dimensionValues.put(key, value);
            if (warnOnOverwrite && previousValue != null && !previousValue.equals(value)
                    && ReportedOverwrites.KEYS.add(key)) {
                LOGGER.warn("Dimension \"{}\" has already been added. The previous value will be overwritten.", key);
            }
        }
    }

    private static class ReportedOverwrites {
        private static final Set<String> KEYS = ConcurrentHashMap.newKeySet();
    }

    @Override
    public void captureColdStartMetric(Context context,
            software.amazon.lambda.powertools.metrics.model.DimensionSet dimensions) {
        if (isColdStart()) {
            flushMetrics(metrics -> {
                MetricsUtils.addRequestIdAndXrayTraceIdIfAvailable(context, metrics);
                if (dimensions != null) {
                    metrics.setDefaultDimensions(dimensions);
                }
                metrics.addMetric(COLD_START_METRIC, 1, MetricUnit.COUNT);
            });
        }
    }

    @Override
    public void captureColdStartMetric(software.amazon.lambda.powertools.metrics.model.DimensionSet dimensions) {
        captureColdStartMetric(null, dimensions);
    }

    @Override
    public void flushMetrics(Consumer<Metrics> metricsConsumer) {
        if (isMetricsDisabled()) {
            LOGGER.debug("Metrics are disabled, skipping single metric flush");
            return;
        }
        // Create a new instance, inheriting namespace, default dimensions, and metadata
        EmfMetricsLogger metrics = new EmfMetricsLogger(environmentProvider, new MetricsContext());
        if (namespace != null) {
            metrics.setNamespace(this.namespace);
        }
        if (!defaultDimensions.isEmpty()) {
            metrics.setDefaultDimensions(
                    software.amazon.lambda.powertools.metrics.model.DimensionSet.of(defaultDimensions));
        }
        properties.forEach(metrics::addMetadata);

        metricsConsumer.accept(metrics);

        metrics.flush();
    }

    private boolean isMetricsDisabled() {
        String disabledValue = System.getenv(METRICS_DISABLED_ENV_VAR);
        return "true".equalsIgnoreCase(disabledValue);
    }

    private Unit convertUnit(MetricUnit unit) {
        switch (unit) {
            case SECONDS:
                return Unit.SECONDS;
            case MICROSECONDS:
                return Unit.MICROSECONDS;
            case MILLISECONDS:
                return Unit.MILLISECONDS;
            case BYTES:
                return Unit.BYTES;
            case KILOBYTES:
                return Unit.KILOBYTES;
            case MEGABYTES:
                return Unit.MEGABYTES;
            case GIGABYTES:
                return Unit.GIGABYTES;
            case TERABYTES:
                return Unit.TERABYTES;
            case BITS:
                return Unit.BITS;
            case KILOBITS:
                return Unit.KILOBITS;
            case MEGABITS:
                return Unit.MEGABITS;
            case GIGABITS:
                return Unit.GIGABITS;
            case TERABITS:
                return Unit.TERABITS;
            case PERCENT:
                return Unit.PERCENT;
            case COUNT:
                return Unit.COUNT;
            case BYTES_SECOND:
                return Unit.BYTES_SECOND;
            case KILOBYTES_SECOND:
                return Unit.KILOBYTES_SECOND;
            case MEGABYTES_SECOND:
                return Unit.MEGABYTES_SECOND;
            case GIGABYTES_SECOND:
                return Unit.GIGABYTES_SECOND;
            case TERABYTES_SECOND:
                return Unit.TERABYTES_SECOND;
            case BITS_SECOND:
                return Unit.BITS_SECOND;
            case KILOBITS_SECOND:
                return Unit.KILOBITS_SECOND;
            case MEGABITS_SECOND:
                return Unit.MEGABITS_SECOND;
            case GIGABITS_SECOND:
                return Unit.GIGABITS_SECOND;
            case TERABITS_SECOND:
                return Unit.TERABITS_SECOND;
            case COUNT_SECOND:
                return Unit.COUNT_SECOND;
            case NONE:
            default:
                return Unit.NONE;
        }
    }
}
