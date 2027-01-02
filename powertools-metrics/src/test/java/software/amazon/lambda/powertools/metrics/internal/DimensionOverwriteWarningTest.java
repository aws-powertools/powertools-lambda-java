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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.cloudwatchlogs.emf.environment.EnvironmentProvider;
import software.amazon.cloudwatchlogs.emf.model.MetricsContext;
import software.amazon.lambda.powertools.metrics.Metrics;
import software.amazon.lambda.powertools.metrics.model.DimensionSet;

@SetEnvironmentVariable(key = "POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE", value = "true")
class DimensionOverwriteWarningTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final PrintStream standardOut = System.out;
    private Metrics metrics;

    @BeforeEach
    void setUp() {
        metrics = newMetrics();
        System.setOut(new PrintStream(output));
    }

    @AfterEach
    void tearDown() {
        System.setOut(standardOut);
    }

    @Test
    @ClearEnvironmentVariable(key = "POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE")
    void shouldBeSilentByDefault() throws Exception {
        assertSilentOverwrite("UnsetWarning");
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE", value = "false")
    void shouldBeSilentWhenDisabled() throws Exception {
        assertSilentOverwrite("DisabledWarning");
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE", value = "yes")
    void shouldBeSilentUnlessExplicitlyTrue() throws Exception {
        assertSilentOverwrite("NonBooleanWarning");
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE", value = "TrUe")
    void shouldEnableWarningsCaseInsensitively() throws Exception {
        metrics.addDimension("MixedCaseWarning", "first");
        metrics.addDimension("MixedCaseWarning", "second");

        assertThat(flush().path("MixedCaseWarning").asText()).isEqualTo("second");
        assertThat(warningsFor("MixedCaseWarning")).hasSize(1);
    }

    @Test
    void shouldNotWarnForNewKeysOrIdenticalValues() throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of("SameDefault", "production"));
        metrics.addDimension("SameDefault", "production");
        metrics.addDimension("SameCustom", "staging");
        metrics.addDimension("SameCustom", "staging");

        JsonNode emf = flush();
        assertThat(emf.path("SameDefault").asText()).isEqualTo("production");
        assertThat(emf.path("SameCustom").asText()).isEqualTo("staging");
        assertThat(warningsFor("SameDefault")).isEmpty();
        assertThat(warningsFor("SameCustom")).isEmpty();
    }

    @Test
    void shouldWarnOncePerKeyAcrossLoggersAndFlushesWithoutLoggingValues() throws Exception {
        String key = "SharedWarning";
        metrics.setDefaultDimensions(DimensionSet.of(key, "private-production"));
        metrics.addDimension(key, "private-staging");
        metrics.addDimension(key, "private-final");
        assertThat(flush().path(key).asText()).isEqualTo("private-final");
        assertThat(flush().path(key).asText()).isEqualTo("private-production");
        metrics.addDimension(key, "private-next");
        assertThat(flush().path(key).asText()).isEqualTo("private-next");

        Metrics anotherLogger = newMetrics();
        anotherLogger.addDimension(key, "another-first");
        anotherLogger.addDimension(key, "another-last");
        anotherLogger.addMetric("Count", 1);
        anotherLogger.flush();
        assertThat(readOutput().path(key).asText()).isEqualTo("another-last");

        List<String> warnings = warningsFor(key);
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0)).contains("WARN", EmfMetricsLogger.class.getName(), key)
                .doesNotContain("private-production", "private-staging", "private-final", "private-next");
    }

    @Test
    void shouldPreserveOverlappingEmfDimensionSetsAndFinalValues() throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of("OverlapA", "default-a", "OverlapB", "default-b"));
        metrics.addDimension("OverlapA", "custom-a");
        metrics.addDimension(DimensionSet.of("OverlapB", "custom-b", "OverlapC", "custom-c"));
        metrics.addDimension(DimensionSet.of("OverlapA", "final-a", "OverlapB", "final-b"));

        JsonNode emf = flush();
        assertThat(emf.path("OverlapA").asText()).isEqualTo("final-a");
        assertThat(emf.path("OverlapB").asText()).isEqualTo("final-b");
        assertThat(emf.path("OverlapC").asText()).isEqualTo("custom-c");
        assertThat(emf.at("/_aws/CloudWatchMetrics/0/Dimensions"))
                .isEqualTo(objectMapper.readTree("[[\"OverlapA\"],[\"OverlapB\",\"OverlapC\"],"
                        + "[\"OverlapA\",\"OverlapB\"]]"));
        assertThat(warningsFor("OverlapA")).hasSize(1);
        assertThat(warningsFor("OverlapB")).hasSize(1);
        assertThat(warningsFor("OverlapC")).isEmpty();
    }

    @Test
    void shouldForgetCustomDimensionsWhenReplacingDefaults() throws Exception {
        metrics.addDimension("ReplacedCustom", "old");
        metrics.setDefaultDimensions(DimensionSet.of("ReplacementDefault", "new"));
        metrics.addDimension("ReplacedCustom", "new");
        metrics.addDimension("ReplacementDefault", "new");

        JsonNode emf = flush();
        assertThat(emf.path("ReplacedCustom").asText()).isEqualTo("new");
        assertThat(emf.path("ReplacementDefault").asText()).isEqualTo("new");
        assertThat(warningsFor("ReplacedCustom")).isEmpty();
        assertThat(warningsFor("ReplacementDefault")).isEmpty();
    }

    @Test
    void shouldForgetAllDimensionsWhenClearingDefaults() throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of("ClearedDefault", "old"));
        metrics.addDimension("ClearedCustom", "old");
        metrics.clearDefaultDimensions();
        metrics.addDimension("ClearedDefault", "new");
        metrics.addDimension("ClearedCustom", "new");

        JsonNode emf = flush();
        assertThat(emf.path("ClearedDefault").asText()).isEqualTo("new");
        assertThat(emf.path("ClearedCustom").asText()).isEqualTo("new");
        assertThat(warningsFor("ClearedDefault")).isEmpty();
        assertThat(warningsFor("ClearedCustom")).isEmpty();
    }

    @Test
    void shouldRestoreOnlyDefaultsAfterFlush() throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of("RetainedDefault", "default"));
        metrics.addDimension("FlushedCustom", "first");
        flush();
        metrics.addDimension("FlushedCustom", "second");
        metrics.addDimension("RetainedDefault", "custom");

        JsonNode emf = flush();
        assertThat(emf.path("FlushedCustom").asText()).isEqualTo("second");
        assertThat(emf.path("RetainedDefault").asText()).isEqualTo("custom");
        assertThat(warningsFor("FlushedCustom")).isEmpty();
        assertThat(warningsFor("RetainedDefault")).hasSize(1);

        JsonNode next = flush();
        assertThat(next.has("FlushedCustom")).isFalse();
        assertThat(next.path("RetainedDefault").asText()).isEqualTo("default");
    }

    @Test
    void shouldNotResetDimensionsWhenNoMetricsWereFlushed() throws Exception {
        metrics.addDimension("UnflushedCustom", "first");
        metrics.flush();
        metrics.addDimension("UnflushedCustom", "second");

        assertThat(flush().path("UnflushedCustom").asText()).isEqualTo("second");
        assertThat(warningsFor("UnflushedCustom")).hasSize(1);
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_METRICS_DISABLED", value = "true")
    void shouldNotResetDimensionsWhenFlushingIsDisabled() throws Exception {
        metrics.addDimension("DisabledFlushCustom", "first");
        metrics.addMetric("Count", 1);
        metrics.flush();
        metrics.addDimension("DisabledFlushCustom", "second");

        assertThat(output.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(warningsFor("DisabledFlushCustom")).hasSize(1);
    }

    @Test
    void shouldTrackDimensionsAlreadyInTheEmfContext() throws Exception {
        MetricsContext context = new MetricsContext();
        context.setDimensions(software.amazon.cloudwatchlogs.emf.model.DimensionSet.of("InitialContext", "first"));
        metrics = new EmfMetricsLogger(new EnvironmentProvider(), context);
        metrics.setNamespace("OverwriteWarningTests");
        metrics.addDimension("InitialContext", "second");

        assertThat(flush().path("InitialContext").asText()).isEqualTo("second");
        assertThat(warningsFor("InitialContext")).hasSize(1);
    }

    @Test
    void shouldUseReplacedDefaultsRatherThanStaleCustomValues() throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of("ReplacedSameKey", "first"));
        metrics.setDefaultDimensions(DimensionSet.of("ReplacedSameKey", "second"));
        metrics.addDimension("ReplacedSameKey", "second");
        assertThat(flush().path("ReplacedSameKey").asText()).isEqualTo("second");
        assertThat(warningsFor("ReplacedSameKey")).isEmpty();

        metrics.addDimension("ReplacedSameKey", "third");
        assertThat(flush().path("ReplacedSameKey").asText()).isEqualTo("third");
        assertThat(warningsFor("ReplacedSameKey")).hasSize(1);
    }

    @Test
    void shouldShareWarningsButNotCustomDimensionsWithSeparateMetricsContexts() throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of("SeparateDefault", "default"));
        metrics.addDimension("ParentCustom", "parent");
        metrics.flushMetrics(separate -> {
            separate.addDimension("SeparateDefault", "child");
            separate.addDimension("ParentCustom", "child");
            separate.addMetric("Count", 1);
        });
        JsonNode child = readOutput();
        assertThat(child.path("SeparateDefault").asText()).isEqualTo("child");
        assertThat(child.path("ParentCustom").asText()).isEqualTo("child");
        metrics.addDimension("SeparateDefault", "parent");
        JsonNode parent = flush();
        assertThat(parent.path("SeparateDefault").asText()).isEqualTo("parent");
        assertThat(parent.path("ParentCustom").asText()).isEqualTo("parent");
        assertThat(warningsFor("SeparateDefault")).hasSize(1);
        assertThat(warningsFor("ParentCustom")).isEmpty();
    }

    @Test
    void shouldNotWarnOrConsumeWarningForRejectedDimensions() throws Exception {
        metrics.addDimension("RejectedValue", "first");
        assertThatThrownBy(() -> metrics.addDimension("RejectedValue", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metrics.addDimension(null)).isInstanceOf(IllegalArgumentException.class);
        metrics.addDimension(uncheckedDimension("RejectedValue", "\u0001"));
        assertThat(warningsFor("RejectedValue")).isEmpty();
        assertThat(flush().path("RejectedValue").asText()).isEqualTo("first");

        metrics.addDimension("RejectedValue", "second");
        metrics.addDimension("RejectedValue", "third");
        assertThat(flush().path("RejectedValue").asText()).isEqualTo("third");
        assertThat(warningsFor("RejectedValue")).hasSize(1);
    }

    @Test
    void shouldNotTrackDefaultsRejectedByEmf() throws Exception {
        metrics.setDefaultDimensions(uncheckedDimension("RejectedDefault", "\u0001"));
        metrics.addDimension("RejectedDefault", "valid");

        assertThat(flush().path("RejectedDefault").asText()).isEqualTo("valid");
        assertThat(warningsFor("RejectedDefault")).isEmpty();
    }

    private void assertSilentOverwrite(String key) throws Exception {
        metrics.setDefaultDimensions(DimensionSet.of(key, "default"));
        metrics.addDimension(key, "first");
        metrics.addDimension(key, "last");
        assertThat(flush().path(key).asText()).isEqualTo("last");
        assertThat(warningsFor(key)).isEmpty();
    }

    private Metrics newMetrics() {
        Metrics logger = new EmfMetricsLogger(new EnvironmentProvider(), new MetricsContext());
        logger.setNamespace("OverwriteWarningTests");
        return logger;
    }

    private JsonNode flush() throws Exception {
        metrics.addMetric("Count", 1);
        metrics.flush();
        return readOutput();
    }

    private JsonNode readOutput() throws Exception {
        JsonNode emf = objectMapper.readTree(output.toString(StandardCharsets.UTF_8));
        output.reset();
        return emf;
    }

    private List<String> warningsFor(String key) throws Exception {
        Path logFile = Path.of("target", "metrics-test.log");
        if (!Files.exists(logFile)) {
            return Collections.emptyList();
        }
        return Files.readAllLines(logFile, StandardCharsets.UTF_8).stream()
                .filter(line -> line.contains("Dimension \"" + key + "\""))
                .collect(Collectors.toList());
    }

    private DimensionSet uncheckedDimension(String key, String value) {
        return new DimensionSet() {
            @Override
            public Map<String, String> getDimensions() {
                return Collections.singletonMap(key, value);
            }
        };
    }
}
