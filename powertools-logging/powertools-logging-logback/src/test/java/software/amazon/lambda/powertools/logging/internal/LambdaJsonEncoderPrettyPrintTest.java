/*
 * Copyright 2027 Amazon.com, Inc. or its affiliates.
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

package software.amazon.lambda.powertools.logging.internal;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;
import software.amazon.lambda.powertools.logging.argument.StructuredArguments;
import software.amazon.lambda.powertools.logging.logback.LambdaJsonEncoder;

class LambdaJsonEncoderPrettyPrintTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MESSAGE = "Quotes \" and backslashes \\\\ with punctuation { [ ] } , :\n\t雪";

    @TempDir
    Path directory;

    @Test
    void shouldIndentWithoutChangingJsonContentOrFieldOrder() throws Exception {
        LoggerContext context = new LoggerContext();
        try {
            LoggingEvent event = new LoggingEvent("fqcn", context.getLogger("pretty"), Level.INFO, MESSAGE,
                    new IllegalStateException(MESSAGE), new Object[] {
                        StructuredArguments.entry("nested", Collections.singletonMap("items",
                                new Object[] {Collections.emptyMap(), Collections.emptyList(), MESSAGE, true, null, 12})),
                        StructuredArguments.json("raw", "{ \"empty\": [ ], \"object\": { }, \"array\": [1, {\"two\": 2}] }")
                    });
            event.setMDCPropertyMap(Collections.singletonMap("context", MESSAGE));
            LambdaJsonEncoder encoder = new LambdaJsonEncoder();
            encoder.setPrettyPrint(false);
            String compact = new String(encoder.encode(event), UTF_8);

            encoder.setPrettyPrint(true);
            String pretty = new String(encoder.encode(event), UTF_8);

            assertThat(pretty.lines().count()).isGreaterThan(1);
            assertThat(pretty).contains("\n  ").endsWith("}\n").doesNotEndWith("\n\n");
            JsonNode parsed = MAPPER.readTree(pretty);
            assertThat(parsed).isEqualTo(MAPPER.readTree(compact));
            assertThat(parsed.path("message").asText()).isEqualTo(MESSAGE);
            assertThat(parsed.path("context").asText()).isEqualTo(MESSAGE);
            assertThat(parsed.path("nested").path("items").get(2).asText()).isEqualTo(MESSAGE);
            // Jackson's compact serialization preserves object field order, unlike JsonNode equality.
            assertThat(MAPPER.writeValueAsString(parsed))
                    .isEqualTo(MAPPER.writeValueAsString(MAPPER.readTree(compact)));
        } finally {
            context.stop();
        }
    }

    @Test
    @ClearEnvironmentVariable(key = "POWERTOOLS_DEV")
    void shouldDefaultToCompactOutput() throws Exception {
        assertCompact(encode(new LambdaJsonEncoder()));
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_DEV", value = "false")
    void shouldKeepCompactOutputWhenDevelopmentModeIsFalse() throws Exception {
        assertCompact(encode(new LambdaJsonEncoder()));
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_DEV", value = "true")
    void shouldDefaultToPrettyOutputInDevelopmentMode() throws Exception {
        String output = encode(new LambdaJsonEncoder());
        assertThat(output.lines().count()).isGreaterThan(1);
        assertThat(MAPPER.readTree(output).path("message").asText()).isEqualTo(MESSAGE);
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_DEV", value = "true")
    void shouldAllowExplicitFalseToOverrideDevelopmentMode() throws Exception {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setPrettyPrint(false);
        assertCompact(encode(encoder));
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_DEV", value = "false")
    void shouldEnablePrettyOutputThroughLogbackXml() throws Exception {
        String output = logUsingXml("true");
        assertThat(output.lines().count()).isGreaterThan(1);
        assertThat(MAPPER.readTree(output).path("message").asText()).isEqualTo(MESSAGE);
    }

    @Test
    @SetEnvironmentVariable(key = "POWERTOOLS_DEV", value = "true")
    void shouldOverrideDevelopmentModeThroughLogbackXml() throws Exception {
        assertCompact(logUsingXml("false"));
    }

    private String logUsingXml(String prettyPrint) throws Exception {
        Path output = directory.resolve("output.json");
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        try {
            context.putProperty("outputFile", output.toString());
            context.putProperty("prettyPrint", prettyPrint);
            JoranConfigurator configurator = new JoranConfigurator();
            configurator.setContext(context);
            configurator.doConfigure(getClass().getResource("/logback-pretty-print-test.xml"));
            context.getLogger("consumer").info(MESSAGE);
        } finally {
            context.stop();
        }
        return Files.readString(output);
    }

    private static String encode(LambdaJsonEncoder encoder) {
        LoggerContext context = new LoggerContext();
        try {
            LoggingEvent event = new LoggingEvent("fqcn", context.getLogger("pretty"), Level.INFO, MESSAGE, null, null);
            event.setMDCPropertyMap(Collections.emptyMap());
            return new String(encoder.encode(event), UTF_8);
        } finally {
            context.stop();
        }
    }

    private static void assertCompact(String output) throws Exception {
        assertThat(output.lines().count()).isEqualTo(1);
        assertThat(output).endsWith("}\n");
        assertThat(MAPPER.readTree(output).path("message").asText()).isEqualTo(MESSAGE);
    }
}
