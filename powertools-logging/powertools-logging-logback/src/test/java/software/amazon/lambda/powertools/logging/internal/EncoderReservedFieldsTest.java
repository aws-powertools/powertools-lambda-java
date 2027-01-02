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

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.KeyValuePair;
import software.amazon.lambda.powertools.logging.logback.LambdaEcsEncoder;
import software.amazon.lambda.powertools.logging.logback.LambdaJsonEncoder;

class EncoderReservedFieldsTest {
    private static final ObjectMapper STRICT_MAPPER = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final String[] RESERVED_FIELDS = {"level", "message", "timestamp", "error"};

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void shouldKeepEncoderFieldsFromMdcAndFluentEntries() throws IOException {
        for (boolean fluent : new boolean[]{false, true}) {
            for (boolean withThrowable : new boolean[]{false, true}) {
                Logger logger = (Logger) LoggerFactory.getLogger(EncoderReservedFieldsTest.class);
                LoggingEvent event = new LoggingEvent("fqcn", logger, Level.WARN, "original message",
                        withThrowable ? new IllegalStateException("real failure") : null, null);
                event.setTimeStamp(0);
                Map<String, String> mdc = new HashMap<>();
                mdc.put("user_key", "mdc value");
                mdc.put("service", "test-service");
                mdc.put("function_name", "test-function");
                for (String key : RESERVED_FIELDS) {
                    if (fluent) {
                        event.addKeyValuePair(new KeyValuePair(key, "fake fluent value"));
                    } else {
                        mdc.put(key, "fake mdc value");
                    }
                }
                event.addKeyValuePair(new KeyValuePair("fluent_key", "fluent value"));
                event.setMDCPropertyMap(mdc);
                LambdaJsonEncoder encoder = new LambdaJsonEncoder();
                encoder.setTimestampFormatTimezoneId("UTC");
                encoder.start();
                try {
                    JsonNode json = STRICT_MAPPER.readTree(encoder.encode(event));
                    assertThat(json.get("level").asText()).isEqualTo("WARN");
                    assertThat(json.get("message").asText()).isEqualTo("original message");
                    assertThat(json.get("timestamp").asText()).isEqualTo("1970-01-01T00:00:00.000Z");
                    assertThat(json.get("user_key").asText()).isEqualTo("mdc value");
                    assertThat(json.get("fluent_key").asText()).isEqualTo("fluent value");
                    assertThat(json.get("service").asText()).isEqualTo("test-service");
                    assertThat(json.get("function_name").asText()).isEqualTo("test-function");
                    if (withThrowable) {
                        assertThat(json.get("error").get("name").asText())
                                .isEqualTo(IllegalStateException.class.getName());
                        assertThat(json.get("error").get("message").asText()).isEqualTo("real failure");
                        assertThat(json.get("error").get("stack").asText()).isNotEmpty();
                    } else {
                        assertThat(json.has("error")).isFalse();
                    }
                } finally {
                    encoder.stop();
                }
            }
        }
    }

    @Test
    void shouldProtectFieldsThroughLoggerAndAppender() throws IOException {
        Logger logger = (Logger) LoggerFactory.getLogger("reserved-fields-consumer");
        Level previousLevel = logger.getLevel();
        boolean previousAdditive = logger.isAdditive();
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setContext(logger.getLoggerContext());
        encoder.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
        appender.setContext(logger.getLoggerContext());
        appender.setEncoder(encoder);
        appender.setOutputStream(output);
        appender.start();
        logger.setLevel(Level.INFO);
        logger.setAdditive(false);
        logger.addAppender(appender);
        try {
            MDC.clear();
            Arrays.stream(RESERVED_FIELDS).forEach(key -> MDC.put(key, "fake mdc value"));
            MDC.put("service", "consumer-service");
            MDC.put("function_name", "consumer-function");
            MDC.put("user_key", "mdc value");
            logger.atInfo().addKeyValue("level", "fake fluent level")
                    .addKeyValue("message", "fake fluent message")
                    .addKeyValue("timestamp", "fake fluent timestamp")
                    .addKeyValue("error", "fake fluent error")
                    .addKeyValue("fluent_key", "fluent value").log("consumer message");
            JsonNode json = STRICT_MAPPER.readTree(output.toByteArray());
            assertThat(json.get("level").asText()).isEqualTo("INFO");
            assertThat(json.get("message").asText()).isEqualTo("consumer message");
            assertThat(json.get("timestamp").asText()).isNotEqualTo("fake fluent timestamp");
            assertThat(json.has("error")).isFalse();
            assertThat(json.get("service").asText()).isEqualTo("consumer-service");
            assertThat(json.get("function_name").asText()).isEqualTo("consumer-function");
            assertThat(json.get("user_key").asText()).isEqualTo("mdc value");
            assertThat(json.get("fluent_key").asText()).isEqualTo("fluent value");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
            encoder.stop();
            logger.setLevel(previousLevel);
            logger.setAdditive(previousAdditive);
        }
    }

    @Test
    void shouldKeepEcsCustomFieldsUnchanged() throws IOException {
        Logger logger = (Logger) LoggerFactory.getLogger(EncoderReservedFieldsTest.class);
        LoggingEvent event = new LoggingEvent("fqcn", logger, Level.INFO, "ecs message", null, null);
        Map<String, String> mdc = new HashMap<>();
        mdc.put("level", "custom level");
        mdc.put("timestamp", "custom timestamp");
        mdc.put("error", "custom error");
        event.setMDCPropertyMap(mdc);
        LambdaEcsEncoder encoder = new LambdaEcsEncoder();
        JsonNode json = STRICT_MAPPER.readTree(new String(encoder.encode(event), StandardCharsets.UTF_8));
        assertThat(json.get("level").asText()).isEqualTo("custom level");
        assertThat(json.get("timestamp").asText()).isEqualTo("custom timestamp");
        assertThat(json.get("error").asText()).isEqualTo("custom error");
        assertThat(json.get("log.level").asText()).isEqualTo("INFO");
        assertThat(json.get("message").asText()).isEqualTo("ecs message");
    }
}
