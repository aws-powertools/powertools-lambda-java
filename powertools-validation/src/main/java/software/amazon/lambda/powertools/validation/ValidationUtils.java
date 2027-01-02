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

package software.amazon.lambda.powertools.validation;

import com.amazonaws.services.lambda.runtime.serialization.PojoSerializer;
import com.amazonaws.services.lambda.runtime.serialization.events.LambdaEventSerializers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeType;
import com.fasterxml.jackson.databind.node.NullNode;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import io.burt.jmespath.Expression;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Validation utility, used to manually validate Json against Json Schema
 */
public final class ValidationUtils {
    private static final String CLASSPATH = "classpath:";

    private static final Map<String, Schema> schemas = new ConcurrentHashMap<>();

    private ValidationUtils() {
        // Utility class
    }

    /**
     * Validate part of a json object against a json schema
     *
     * @param obj        The object to validate
     * @param jsonSchema The schema used to validate: either the schema itself or a path to file in the classpath: "classpath:/path/to/schema.json"
     * @param envelope   a path to a sub object within obj
     */
    public static void validate(Object obj, String jsonSchema, String envelope) throws ValidationException {
        validate(obj, getJsonSchema(jsonSchema), envelope);
    }

    /**
     * Validate part of a json object against a json schema
     *
     * @param obj        The object to validate
     * @param jsonSchema The schema used to validate
     * @param envelope   a path to a sub object within obj
     */
    public static void validate(Object obj, Schema jsonSchema, String envelope) throws ValidationException {
        if (envelope == null || envelope.isEmpty()) {
            validate(obj, jsonSchema);
            return;
        }
        JsonNode subNode;
        try {
            PojoSerializer pojoSerializer =
                    LambdaEventSerializers.serializerFor(obj.getClass(), ClassLoader.getSystemClassLoader());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            pojoSerializer.toJson(obj, out);
            JsonNode jsonNode = ValidationConfig.get().getObjectMapper().readTree(out.toString("UTF-8"));
            Expression<JsonNode> expression = ValidationConfig.get().getJmesPath().compile(envelope);
            subNode = expression.search(jsonNode);
            if (subNode == null || subNode instanceof NullNode) {
                throw new ValidationException("Envelope not found in the object");
            }
        } catch (Exception e) {
            throw new ValidationException("Cannot find envelope <" + envelope + "> in the object <" + obj + ">", e);
        }
        if (subNode.getNodeType() == JsonNodeType.ARRAY) {
            subNode.forEach(jsonNode -> validate(jsonNode, jsonSchema));
        } else if (subNode.getNodeType() == JsonNodeType.OBJECT) {
            validate(subNode, jsonSchema);
        } else if (subNode.getNodeType() == JsonNodeType.STRING) {
            // try to validate as json string
            try {
                validate(subNode.asText(), jsonSchema);
            } catch (ValidationException e) {
                throw new ValidationException(
                        "Invalid format for '" + envelope + "': 'STRING' and no JSON found in it.");
            }
        } else {
            throw new ValidationException("Invalid format for '" + envelope + "': '" + subNode.getNodeType() + "'");
        }
    }

    /**
     * Validate a json object against a json schema
     *
     * @param obj        Object to validate
     * @param jsonSchema The schema used to validate: either the schema itself or a path to file in the classpath: "classpath:/path/to/schema.json"
     * @throws ValidationException if validation fails
     */
    public static void validate(Object obj, String jsonSchema) throws ValidationException {
        validate(obj, getJsonSchema(jsonSchema));
    }

    /**
     * Validate a json object against a json schema
     *
     * @param obj        Object to validate
     * @param jsonSchema The schema used to validate
     * @throws ValidationException if validation fails
     */
    public static void validate(Object obj, Schema jsonSchema) throws ValidationException {
        JsonNode jsonNode;
        try {
            jsonNode = ValidationConfig.get().getObjectMapper().valueToTree(obj);
        } catch (Exception e) {
            throw new ValidationException("Object <" + obj + "> is not valid against the schema provided", e);
        }

        validate(jsonNode, jsonSchema);
    }

    /**
     * Validate a json object (in string format) against a json schema
     *
     * @param json       Json in string format
     * @param jsonSchema The schema used to validate: either the schema itself or a path to file in the classpath: "classpath:/path/to/schema.json"
     * @throws ValidationException if validation fails
     */
    public static void validate(String json, String jsonSchema) throws ValidationException {
        validate(json, getJsonSchema(jsonSchema));
    }

    /**
     * Validate a json object (in string format) against a json schema
     *
     * @param json       json in string format
     * @param jsonSchema the schema used to validate json string
     * @throws ValidationException if validation fails
     */
    public static void validate(String json, Schema jsonSchema) throws ValidationException {
        JsonNode jsonNode;
        try {
            jsonNode = ValidationConfig.get().getObjectMapper().readTree(json);
        } catch (Exception e) {
            throw new ValidationException("Json <" + json + "> is not valid against the schema provided", e);
        }

        validate(jsonNode, jsonSchema);
    }

    /**
     * Validate a json object (in map format) against a json schema
     *
     * @param map        Map to be transformed in json and validated against the schema
     * @param jsonSchema The schema used to validate: either the schema itself or a path to file in the classpath: "classpath:/path/to/schema.json"
     * @throws ValidationException if validation fails
     */
    public static void validate(Map<String, Object> map, String jsonSchema) throws ValidationException {
        validate(map, getJsonSchema(jsonSchema));
    }

    /**
     * Validate a json object (in map format) against a json schema
     *
     * @param map        Map to be transformed in json and validated against the schema
     * @param jsonSchema the schema used to validate json map
     * @throws ValidationException if validation fails
     */
    public static void validate(Map<String, Object> map, Schema jsonSchema) throws ValidationException {
        validate(toJsonNode(map), jsonSchema);
    }

    /**
     * Validate the detail of an EventBridge event, keeping error locations relative to that detail.
     *
     * @param detail     the detail map from the event
     * @param jsonSchema the schema for the detail
     * @throws ValidationException if validation fails
     */
    public static void validateEventBridgeDetail(Map<String, Object> detail, Schema jsonSchema)
            throws ValidationException {
        validateNode(toJsonNode(detail), jsonSchema, "detail");
    }

    private static JsonNode toJsonNode(Map<String, Object> map) {
        try {
            return ValidationConfig.get().getObjectMapper().valueToTree(map);
        } catch (Exception e) {
            throw new ValidationException("Map <" + map + "> cannot be converted to json for validation", e);
        }
    }

    /**
     * Validate a json object (in JsonNode format) against a json schema.<br>
     * Perform the actual validation.
     *
     * @param jsonNode   Json to be validated against the schema
     * @param jsonSchema The schema used to validate: either the schema itself or a path to file in the classpath: "classpath:/path/to/schema.json"
     * @throws ValidationException if validation fails
     */
    public static void validate(JsonNode jsonNode, String jsonSchema) throws ValidationException {
        validate(jsonNode, getJsonSchema(jsonSchema));
    }

    /**
     * Validate a json object (in JsonNode format) against a json schema.<br>
     * Perform the actual validation.
     *
     * @param jsonNode   json to be validated against the schema
     * @param jsonSchema the schema to validate json node
     * @throws ValidationException if validation fails
     */
    public static void validate(JsonNode jsonNode, Schema jsonSchema) throws ValidationException {
        validateNode(jsonNode, jsonSchema, null);
    }

    private static void validateNode(JsonNode jsonNode, Schema jsonSchema, String validatedPath) {
        List<Error> validationMessages = jsonSchema.validate(jsonNode);
        if (!validationMessages.isEmpty()) {
            String message;
            try {
                message = ValidationConfig.get().getObjectMapper()
                        .writeValueAsString(new ValidationErrors(validationMessages, validatedPath));
            } catch (JsonProcessingException e) {
                message = validationMessages.stream().map(Error::toString)
                        .collect(Collectors.joining(", "));
            }
            throw new ValidationException(message);
        }
    }

    /**
     * Retrieve {@link Schema} from string (either the schema itself, either from the classpath).<br/>
     * No validation of the schema will be performed (equivalent to <pre>getJsonSchema(schema, false)</pre><br/>
     * Store it in memory to avoid reloading it.<br/>
     *
     * @param schema either the schema itself of a "classpath:/path/to/schema.json"
     * @return the loaded json schema
     */
    public static Schema getJsonSchema(String schema) {
        return getJsonSchema(schema, false);
    }

    /**
     * Retrieve {@link Schema} from string (either the schema itself, either from the classpath).<br/>
     * Optional: validate the schema against the version specifications.<br/>
     * Store it in memory to avoid reloading it.<br/>
     *
     * @param schema         either the schema itself of a "classpath:/path/to/schema.json"
     * @param validateSchema specify if the schema itself must be validated against specifications
     * @return the loaded json schema
     */
    public static Schema getJsonSchema(String schema, boolean validateSchema) {
        Schema jsonSchema = schemas.computeIfAbsent(schema, ValidationUtils::createJsonSchema);

        if (validateSchema) {
            validateSchema(schema, jsonSchema);
        }

        return jsonSchema;
    }

    private static Schema createJsonSchema(String schema) {
        Schema jsonSchema;
        if (schema.startsWith(CLASSPATH)) {
            try {
                jsonSchema = ValidationConfig.get().getFactory().getSchema(SchemaLocation.of(schema));
            } catch (Exception e) {
                String filePath = schema.substring(CLASSPATH.length());
                throw new IllegalArgumentException(
                        "'" + schema + "' is invalid, verify '" + filePath + "' is in your classpath", e);
            }
        } else {
            jsonSchema = ValidationConfig.get().getFactory().getSchema(schema);
        }

        return jsonSchema;
    }

    private static void validateSchema(String schema, Schema jsonSchema) {
        String schemaId = jsonSchema.getSchemaContext().getDialect().getId()
                .replace("https://json-schema.org", "").replace("http://json-schema.org", "");
        try {
            validate(jsonSchema.getSchemaNode(),
                    getJsonSchema(CLASSPATH + schemaId));
        } catch (ValidationException ve) {
            throw new IllegalArgumentException(
                    "The schema " + schema + " is not valid, it does not respect the specification " + schemaId, ve);
        }
    }

    /**
     *
     */
    public static final class ValidationErrors {

        private final List<Error> errors;

        @JsonProperty("validatedPath")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private final String validatedPath;

        private ValidationErrors(List<Error> errors, String validatedPath) {
            this.errors = errors;
            this.validatedPath = validatedPath;
        }

        public List<Error> getValidationErrors() {
            return Collections.unmodifiableList(errors);
        }
    }
}
