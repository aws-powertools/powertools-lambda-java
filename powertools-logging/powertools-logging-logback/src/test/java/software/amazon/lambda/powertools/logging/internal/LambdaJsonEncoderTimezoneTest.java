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

package software.amazon.lambda.powertools.logging.internal;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import software.amazon.lambda.powertools.logging.logback.LambdaJsonEncoder;

@Isolated("Changes the JVM default timezone")
class LambdaJsonEncoderTimezoneTest {
    private static final Instant EVENT_TIME = Instant.parse("2026-07-15T12:34:56.789Z");

    @Test
    void shouldEmitDefaultTimestampAtEventInstant() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        for (Instant instant : new Instant[] {EVENT_TIME, Instant.parse("2026-01-15T12:34:56.789Z")}) {
            assertThat(Instant.parse(timestamp(encoder, instant))).isEqualTo(instant);
        }
    }

    @Test
    void shouldUseSystemTimeZoneForCustomFormat() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setTimestampFormat("yyyy-MM-dd HH:mm:ss.SSS XXX");

        assertThat(timestamp(encoder, EVENT_TIME)).isEqualTo("2026-07-15 08:34:56.789 -04:00");
    }

    @Test
    void shouldPreserveExplicitDefaultPatternConfiguration() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setTimestampFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'");

        assertThat(timestamp(encoder, EVENT_TIME)).isEqualTo("2026-07-15T08:34:56.789Z");
    }

    @Test
    void shouldHonorExplicitTimeZoneWithDefaultFormat() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setTimestampFormatTimezoneId("Asia/Tokyo");

        assertThat(timestamp(encoder, EVENT_TIME)).isEqualTo("2026-07-15T21:34:56.789Z");
    }

    @Test
    void shouldHonorExplicitTimeZoneAfterFormat() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setTimestampFormat("yyyy-MM-dd HH:mm:ss.SSS XXX");
        encoder.setTimestampFormatTimezoneId("Asia/Tokyo");

        assertThat(timestamp(encoder, EVENT_TIME)).isEqualTo("2026-07-15 21:34:56.789 +09:00");
    }

    @Test
    void shouldHonorExplicitTimeZoneBeforeFormat() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setTimestampFormatTimezoneId("Asia/Tokyo");
        encoder.setTimestampFormat("yyyy-MM-dd HH:mm:ss.SSS XXX");

        assertThat(timestamp(encoder, EVENT_TIME)).isEqualTo("2026-07-15 21:34:56.789 +09:00");
    }

    @Test
    void shouldPreserveUnformattedTimestamp() throws IOException {
        LambdaJsonEncoder encoder = new LambdaJsonEncoder();
        encoder.setTimestampFormat(null);

        assertThat(timestamp(encoder, EVENT_TIME)).isEqualTo(Long.toString(EVENT_TIME.toEpochMilli()));
    }

    private String timestamp(LambdaJsonEncoder encoder, Instant instant) throws IOException {
        TimeZone originalTimeZone = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            LoggingEvent event = new LoggingEvent();
            event.setLevel(Level.INFO);
            event.setMessage("message");
            event.setMDCPropertyMap(Collections.emptyMap());
            event.setTimeStamp(instant.toEpochMilli());
            return new ObjectMapper().readTree(encoder.encode(event)).get("timestamp").asText();
        } finally {
            TimeZone.setDefault(originalTimeZone);
        }
    }
}
