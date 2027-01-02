---
title: Metrics
description: Core utility
---

Metrics creates custom metrics asynchronously by logging metrics to standard output following [Amazon CloudWatch Embedded Metric Format (EMF)](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch_Embedded_Metric_Format.html).

These metrics can be visualized through [Amazon CloudWatch Console](https://aws.amazon.com/cloudwatch/).

## Key features

- Aggregate up to 100 metrics using a single [CloudWatch EMF](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch_Embedded_Metric_Format_Specification.html){target="\_blank"} object (large JSON blob)
- Validating your metrics against common metric definitions mistakes (for example, metric unit, values, max dimensions, max metrics)
- Metrics are created asynchronously by the CloudWatch service. You do not need any custom stacks, and there is no impact to Lambda function latency
- Support for creating one off metrics with different dimensions
- GraalVM support

## Terminologies

If you're new to Amazon CloudWatch, there are some terminologies you must be aware of before using this utility:

- **Namespace**. It's the highest level container that will group multiple metrics from multiple services for a given application, for example `ServerlessAirline`.
- **Dimensions**. Metrics metadata in key-value format. They help you slice and dice metrics visualization, for example `ColdStart` metric by `service`.
- **Metric**. It's the name of the metric, for example: `SuccessfulBooking` or `UpdatedBooking`.
- **Unit**. It's a value representing the unit of measure for the corresponding metric, for example: `Count` or `Seconds`.
- **Resolution**. It's a value representing the storage resolution for the corresponding metric. Metrics can be either `Standard` or `High` resolution. Read more about CloudWatch Periods [here](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/cloudwatch_concepts.html#Resolution_definition).

Visit the AWS documentation for a complete explanation for [Amazon CloudWatch concepts](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/cloudwatch_concepts.html).

<figure>
  <img src="../../media/metrics_terminology.png" />
  <figcaption>Metric terminology, visually explained</figcaption>
</figure>

## Install

=== "Maven"

    ```xml hl_lines="3-7 16 18 24-27"
    <dependencies>
        ...
        <dependency>
            <groupId>software.amazon.lambda</groupId>
            <artifactId>powertools-metrics</artifactId>
            <version>{{ powertools.version }}</version>
        </dependency>
        ...
    </dependencies>
    ...
    <!-- configure the aspectj-maven-plugin to compile-time weave (CTW) the aws-lambda-powertools-java aspects into your project -->
    <!-- Note: This AspectJ configuration is not needed when using the functional approach -->
    <build>
        <plugins>
            ...
            <plugin>
                 <groupId>dev.aspectj</groupId>
                 <artifactId>aspectj-maven-plugin</artifactId>
                 <version>1.14</version>
                 <configuration>
                     <source>17</source> <!-- or higher -->
                     <target>17</target> <!-- or higher -->
                     <complianceLevel>17</complianceLevel> <!-- or higher -->
                     <aspectLibraries>
                         <aspectLibrary>
                             <groupId>software.amazon.lambda</groupId>
                             <artifactId>powertools-metrics</artifactId>
                         </aspectLibrary>
                     </aspectLibraries>
                 </configuration>
                <dependencies>
                    <dependency>
                        <groupId>org.aspectj</groupId>
                        <artifactId>aspectjtools</artifactId>
                        <!-- AspectJ compiler version, in sync with runtime -->
                        <version>1.9.22</version>
                    </dependency>
                </dependencies>
                 <executions>
                     <execution>
                         <goals>
                             <goal>compile</goal>
                         </goals>
                     </execution>
                 </executions>
            </plugin>
            ...
        </plugins>
    </build>
    ```

=== "Gradle"

    ```groovy hl_lines="3 11 12"
        plugins {
            id 'java'
            id 'io.freefair.aspectj.post-compile-weaving' version '8.1.0' // Not needed when using the functional approach
        }

        repositories {
            mavenCentral()
        }

        dependencies {
            aspect 'software.amazon.lambda:powertools-metrics:{{ powertools.version }}' // Not needed when using the functional approach
            implementation 'software.amazon.lambda:powertools-metrics:{{ powertools.version }}' // Use this instead of 'aspect' when using the functional approach
        }

        sourceCompatibility = 17
        targetCompatibility = 17
    ```

## Getting started

Metrics has the following global settings that will be used across all metrics emitted. Use your application or main service as the metric namespace to easily group all metrics:

| Setting              | Description                                                                     | Environment variable               | Decorator parameter |
| -------------------- | ------------------------------------------------------------------------------- | ---------------------------------- | ------------------- |
| **Metric namespace** | Logical container where all metrics will be placed e.g. `ServerlessAirline`     | `POWERTOOLS_METRICS_NAMESPACE`     | `namespace`         |
| **Service**          | Optionally, sets **service** metric dimension across all metrics e.g. `payment` | `POWERTOOLS_SERVICE_NAME`          | `service`           |
| **Function name**    | Function name used as dimension for the cold start metric                       | `POWERTOOLS_METRICS_FUNCTION_NAME` | `functionName`      |
| **Disable Metrics**  | Optionally, disables all metrics flushing                                       | `POWERTOOLS_METRICS_DISABLED`      | N/A                 |
| **Warn on dimension overwrite** | Optionally, warns once per dimension key per execution environment when `addDimension` replaces a different value | `POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE` | N/A |

!!! tip "Use your application or main service as the metric namespace to easily group all metrics"

!!! info "`POWERTOOLS_METRICS_DISABLED` will not disable default metrics created by AWS services."

Set `POWERTOOLS_METRICS_WARN_ON_DIMENSION_OVERWRITE=true` to diagnose dimensions added with the same key but a different value, including overrides of default dimensions. This setting is disabled by default. Setting the same value again does not warn. Warnings contain only the dimension key, not its values, and do not change the final EMF output or last-write-wins behavior. Each key warns at most once across metrics instances and flushes in an execution environment.

### Order of Precedence of `Metrics` configuration

The `Metrics` Singleton can be configured by three different interfaces. The following order of precedence applies:

1. `@FlushMetrics` annotation
2. `MetricsBuilder` using Builder pattern (see [Advanced section](#usage-without-flushmetrics-annotation))
3. Environment variables (recommended)

For most use-cases, we recommend using Environment variables and only overwrite settings in code where needed using either the `@FlushMetrics` annotation or `MetricsBuilder` if the annotation cannot be used.

=== "@FlushMetrics annotation"

    ```java hl_lines="9"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.MetricsFactory;

    public class MetricsEnabledHandler implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            // ...
        }
    }
    ```

=== "MetricsBuilder"

    ```java hl_lines="7-8"
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsBuilder;

    public class MetricsEnabledHandler implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsBuilder.builder()
            .withNamespace("ServerlessAirline")
            .withService("payment")
            .build();

        @Override
        public Object handleRequest(Object input, Context context) {
            // ...
            metrics.flush();
        }
    }
    ```

=== "Environment variables"

    ```yaml hl_lines="9 10"
    Resources:
        HelloWorldFunction:
            Type: AWS::Serverless::Function
            Properties:
            ...
            Runtime: java17
            Environment:
                Variables:
                    POWERTOOLS_SERVICE_NAME: payment
                    POWERTOOLS_METRICS_NAMESPACE: ServerlessAirline
    ```

`Metrics` is implemented as a Singleton to keep track of your aggregate metrics in memory and make them accessible anywhere in your code. The `@FlushMetrics` annotation automatically flushes metrics at the end of the Lambda handler execution. Alternatively, you can use the functional approach and manually flush metrics using `metrics.flush()`.

!!!info "Read more about the functional approach in the [advanced section below](#usage-without-flushmetrics-annotation)."

## Creating metrics

You can create metrics using `addMetric`, and manually create dimensions for all your aggregate metrics using `addDimension`. Anywhere in your code, you can access the current `Metrics` Singleton using the `MetricsFactory`.

=== "MetricsEnabledHandler.java"

    ```java hl_lines="13"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsFactory;
    import software.amazon.lambda.powertools.metrics.model.MetricUnit;

    public class MetricsEnabledHandler implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            metrics.addDimension("environment", "prod");
            metrics.addMetric("SuccessfulBooking", 1, MetricUnit.COUNT);
            // ...
        }
    }
    ```

!!! tip "The `MetricUnit` enum facilitates finding a supported metric unit by CloudWatch."

<!-- prettier-ignore-start -->
!!! note "Metrics dimensions"
    CloudWatch EMF supports a max of 9 dimensions per metric. The Metrics utility will validate this limit when adding dimensions.
<!-- prettier-ignore-end -->

### Adding high-resolution metrics

You can create [high-resolution metrics](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/publishingMetrics.html#high-resolution-metrics)
passing a `#!java MetricResolution.HIGH` to the `addMetric` method. If nothing is passed `#!java MetricResolution.STANDARD` will be used.

=== "HigResMetricsHandler.java"

    ```java hl_lines="3 13"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.model.MetricResolution;

    public class MetricsEnabledHandler implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            // ...
            metrics.addMetric("SuccessfulBooking", 1, MetricUnit.COUNT, MetricResolution.HIGH);
        }
    }
    ```

<!-- prettier-ignore-start -->
!!! info "When is it useful?"
    High-resolution metrics are data with a granularity of one second and are very useful in several situations such as telemetry, time series, real-time incident management, and others.
<!-- prettier-ignore-end -->

### Adding dimensions

You can add dimensions to your metrics using the `addDimension` method. You can either pass key-value pairs or you can create higher cardinality dimensions using `DimensionSet`.

=== "KeyValueDimensionHandler.java"

    ```java hl_lines="3 13"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.model.MetricResolution;

    public class MetricsEnabledHandler implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            metrics.addDimension("Dimension", "Value");
            metrics.addMetric("SuccessfulBooking", 1, MetricUnit.COUNT);
        }
    }
    ```

=== "HighCardinalityDimensionHandler.java"

    ```java hl_lines="4 13-14"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.model.MetricResolution;
    import software.amazon.lambda.powertools.metrics.model.DimensionSet;

    public class MetricsEnabledHandler implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            // You can add up to 30 dimensions in a single DimensionSet
            metrics.addDimension(DimensionSet.of("Dimension1", "Value1", "Dimension2", "Value2"));
            metrics.addMetric("SuccessfulBooking", 1, MetricUnit.COUNT);
        }
    }
    ```

### Flushing metrics

The `@FlushMetrics` annotation **validates**, **serializes**, and **flushes** all your metrics. During metrics validation,
if no metrics are provided no exception will be raised. If metrics are provided, and any of the following criteria are
not met, `IllegalStateException` or `IllegalArgumentException` exceptions will be raised.

<!-- prettier-ignore-start -->
!!! tip "Metric validation"
    - Maximum of 30 dimensions (`Service` default dimension counts as a regular dimension)
    - Dimension keys and values cannot be null or empty
    - Metric values must be valid numbers
<!-- prettier-ignore-end -->

If you want to ensure that at least one metric is emitted, you can pass `raiseOnEmptyMetrics = true` to the `@FlushMetrics` annotation:

=== "MetricsRaiseOnEmpty.java"

    ```java hl_lines="6"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;

    public class MetricsRaiseOnEmpty implements RequestHandler<Object, Object> {

        @Override
        @FlushMetrics(raiseOnEmptyMetrics = true)
        public Object handleRequest(Object input, Context context) {
        ...
        }
    }
    ```

## Capturing cold start metric

You can capture cold start metrics automatically with `@FlushMetrics` via the `captureColdStart` variable.

=== "MetricsColdStart.java"

    ```java hl_lines="6"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;

    public class MetricsColdStart implements RequestHandler<Object, Object> {

        @Override
        @FlushMetrics(captureColdStart = true)
        public Object handleRequest(Object input, Context context) {
        ...
        }
    }
    ```

If it's a cold start invocation, this feature will:

- Create a separate EMF blob solely containing a metric named `ColdStart`
- Add `FunctionName` and `Service` dimensions

This has the advantage of keeping cold start metric separate from your application metrics.

You can also specify a custom function name to be used in the cold start metric:

=== "MetricsColdStartCustomFunction.java"

    ```java hl_lines="6"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;

    public class MetricsColdStartCustomFunction implements RequestHandler<Object, Object> {

        @Override
        @FlushMetrics(captureColdStart = true, functionName = "CustomFunction")
        public Object handleRequest(Object input, Context context) {
        ...
        }
    }
    ```

<!-- prettier-ignore-start -->
!!!tip "You can overwrite the default `Service` and `FunctionName` dimensions of the cold start metric"
    Set `#!java @FlushMetrics(captureColdStart = false)` and use the `captureColdStartMetric` method manually:

    ```java hl_lines="6 8"
    public class MetricsColdStartCustomFunction implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(captureColdStart = false)
        public Object handleRequest(Object input, Context context) {
            metrics.captureColdStartMetric(context, DimensionSet.of("CustomDimension", "CustomValue"));
            ...
        }
    }
    ```
<!-- prettier-ignore-end -->

## Advanced

### Adding metadata

You can use `addMetadata` for advanced use cases, where you want to add metadata as part of the serialized metrics object.

<!-- prettier-ignore-start -->
!!! info
    This will not be available during metrics visualization, use Dimensions for this purpose.

!!! info
    Adding metadata with a key that is the same as an existing metric will be ignored.
<!-- prettier-ignore-end -->

=== "App.java"

    ```java hl_lines="13"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsFactory;

    public class App implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "booking-service")
        public Object handleRequest(Object input, Context context) {
            metrics.addMetric("CustomMetric1", 1, MetricUnit.COUNT);
            metrics.addMetadata("booking_id", "1234567890");  // Needs to be added BEFORE flushing
            ...
        }
    }
    ```

This will be available in CloudWatch Logs to ease operations on high cardinal data.

### Setting default dimensions

By default, all metrics emitted via module captures `Service` as one of the default dimensions. This is either specified via `POWERTOOLS_SERVICE_NAME` environment variable or via `service` attribute on `Metrics` annotation.

If you wish to set custom default dimensions, it can be done via `#!java metrics.setDefaultDimensions()`. You can also use the `MetricsBuilder` instead of the `MetricsFactory` to configure **and** retrieve the `Metrics` Singleton at the same time (see `MetricsBuilder.java` tab).

=== "App.java"

    ```java hl_lines="13"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsFactory;
    import software.amazon.lambda.powertools.metrics.model.DimensionSet;

    public class App implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            metrics.setDefaultDimensions(DimensionSet.of("CustomDimension", "booking", "Environment", "prod"));
            ...
        }
    }
    ```

=== "MetricsBuilder.java"

    ```java hl_lines="8-10"
    import software.amazon.lambda.powertools.metrics.FlushMetrics;
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsFactory;
    import software.amazon.lambda.powertools.metrics.model.DimensionSet;

    public class App implements RequestHandler<Object, Object> {

        private static final Metrics metrics = MetricsBuilder.builder()
            .withDefaultDimensions(DimensionSet.of("CustomDimension", "booking", "Environment", "prod"))
            .build();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            metrics.addMetric("CustomMetric1", 1, MetricUnit.COUNT);
            ...
        }
    }
    ```

<!-- prettier-ignore-start -->
!!!note
    Overwriting the default dimensions will also overwrite the default `Service` dimension. If you wish to keep `Service` in your default dimensions, you need to add it manually.
<!-- prettier-ignore-end -->

### Creating metrics with different configuration

You can create metrics with different configurations e.g. different namespace and/or dimensions using `flushMetrics()`:

=== "App.java"

    ```java hl_lines="12-22"
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsFactory;
    import software.amazon.lambda.powertools.metrics.model.DimensionSet;
    import software.amazon.lambda.powertools.metrics.model.MetricUnit;

    public class App implements RequestHandler<Object, Object> {
        private static final Metrics metrics = MetricsFactory.getMetricsInstance();

        @Override
        @FlushMetrics(namespace = "ServerlessAirline", service = "payment")
        public Object handleRequest(Object input, Context context) {
            metrics.flushMetrics((customMetrics) -> {
                customMetrics.addMetric("CustomMetric", 1, MetricUnit.COUNT);
                // To optionally set a different namespace
                customMetrics.setNamespace("CustomNamespace");
                // To optionally set different default dimensions
                customMetrics.setDefaultDimensions(DimensionSet.of("CustomDefaultDimension", "value"));
                // To optionally append additional dimensions to default dimensions
                customMetrics.addDimension(DimensionSet.of("CustomDimension", "value"));
                // To optionally add metadata
                customMetrics.addMetadata("CustomMetadata", "value"));
            });
        }
    }
    ```

<!-- prettier-ignore-start -->
!!! info
    Generally, this would be an edge case since you [pay for unique metric](https://aws.amazon.com/cloudwatch/pricing). Keep the following formula in mind:

    **unique metric = (metric_name + dimension_name + dimension_value)**
<!-- prettier-ignore-end -->

### Usage without `@FlushMetrics` annotation

You can use the **functional API** approach (see [usage patterns](../usage-patterns.md#functional-approach)) to work with Metrics without the `@FlushMetrics` annotation. The `Metrics` Singleton provides all configuration options via `MetricsBuilder`. This approach eliminates the AspectJ runtime dependency and is useful if you work in an environment or with a framework that does not leverage the vanilla Lambda `handleRequest` method.

!!!info "The environment variables for Service and Namespace configuration still apply but can be overwritten with `MetricsBuilder` if needed."

The following example shows how to configure a custom `Metrics` Singleton using the Builder pattern. With the functional approach, you must manually flush metrics using `metrics.flush()`.

=== "App.java"

    ```java hl_lines="7-12 19 24"
    import software.amazon.lambda.powertools.metrics.Metrics;
    import software.amazon.lambda.powertools.metrics.MetricsBuilder;
    import software.amazon.lambda.powertools.metrics.model.DimensionSet;
    import software.amazon.lambda.powertools.metrics.model.MetricUnit;

    public class App implements RequestHandler<Object, Object> {
        // Create and configure a Metrics singleton using the functional approach
        private static final Metrics metrics = MetricsBuilder.builder()
            .withNamespace("ServerlessAirline")
            .withRaiseOnEmptyMetrics(true)
            .withService("payment")
            .build();

        @Override
        public Object handleRequest(Object input, Context context) {
            // You can manually capture the cold start metric
            // Lambda context is an optional argument if not available in your environment
            // Dimensions are also optional.
            metrics.captureColdStartMetric(context, DimensionSet.of("FunctionName", "MyFunction", "Service", "payment"));

            // Add metrics
            metrics.addMetric("CustomMetric", 1, MetricUnit.COUNT);
            // Manually flush metrics
            metrics.flush();
        }
    }
    ```

## Testing your code

### Suppressing metrics output

If you would like to suppress metrics output during your unit tests, you can use the `POWERTOOLS_METRICS_DISABLED` environment variable. For example, using Maven you can set in your build plugins:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <environmentVariables>
            <POWERTOOLS_METRICS_DISABLED>true</POWERTOOLS_METRICS_DISABLED>
        </environmentVariables>
    </configuration>
</plugin>
```

### Asserting EMF output

When unit testing your code, you can run assertions against the output generated by the `Metrics` Singleton. For the `EmfMetricsLogger`, you can assert the generated JSON blob following the [CloudWatch EMF specification](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch_Embedded_Metric_Format.html) against your expected output.

Make sure to set a test metrics namespace and service name to run assertions against metrics. For example, by setting the following environment variables in your tests:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <environmentVariables>
            <POWERTOOLS_SERVICE_NAME>TestService</POWERTOOLS_SERVICE_NAME>
            <POWERTOOLS_METRICS_NAMESPACE>TestNamespace</POWERTOOLS_METRICS_NAMESPACE>
        </environmentVariables>
    </configuration>
</plugin>
```

Consider the following example where we redirect the standard output to a custom `PrintStream`. We use the Jackson library to parse the EMF output into a `JsonNode` and run assertions against that.

```java hl_lines="35 40 56-72"
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.lambda.powertools.metrics.model.MetricUnit;

@ExtendWith(MockitoExtension.class)
class MetricsTestExample {

    @Mock
    Context lambdaContext;

    private final PrintStream standardOut = System.out;
    private ByteArrayOutputStream outputStreamCaptor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        outputStreamCaptor = new ByteArrayOutputStream();
        System.setOut(new PrintStream(outputStreamCaptor));
    }

    @AfterEach
    void tearDown() throws Exception {
        System.setOut(standardOut);
    }

    @Test
    void shouldCaptureMetricsFromAnnotatedHandler() throws Exception {
        // Given
        RequestHandler<Map<String, Object>, String> handler = new HandlerWithMetricsAnnotation();
        Map<String, Object> input = new HashMap<>();

        // When
        handler.handleRequest(input, lambdaContext);

        // Then
        String emfOutput = outputStreamCaptor.toString().trim();
        String[] jsonLines = emfOutput.split("\n");

        // First JSON object should be the cold start metric
        JsonNode coldStartNode = objectMapper.readTree(jsonLines[0]);
        assertThat(coldStartNode.has("ColdStart")).isTrue();
        assertThat(coldStartNode.get("ColdStart").asDouble()).isEqualTo(1.0);
        assertThat(coldStartNode.get("_aws").get("CloudWatchMetrics").get(0).get("Namespace").asText())
                .isEqualTo("TestNamespace");
        assertThat(coldStartNode.has("Service")).isTrue();
        assertThat(coldStartNode.get("Service").asText()).isEqualTo("TestService");

        // Second JSON object should be the regular metric
        JsonNode regularNode = objectMapper.readTree(jsonLines[1]);
        assertThat(regularNode.has("test-metric")).isTrue();
        assertThat(regularNode.get("test-metric").asDouble()).isEqualTo(100.0);
        assertThat(regularNode.get("_aws").get("CloudWatchMetrics").get(0).get("Namespace").asText())
                .isEqualTo("TestNamespace");
        assertThat(regularNode.has("Service")).isTrue();
        assertThat(regularNode.get("Service").asText()).isEqualTo("TestService");
    }

    static class HandlerWithMetricsAnnotation implements RequestHandler<Map<String, Object>, String> {
        @Override
        @FlushMetrics(captureColdStart = true)
        public String handleRequest(Map<String, Object> input, Context context) {
            Metrics metrics = MetricsFactory.getMetricsInstance();
            metrics.addMetric("test-metric", 100, MetricUnit.COUNT);
            return "OK";
        }
    }
}
```
