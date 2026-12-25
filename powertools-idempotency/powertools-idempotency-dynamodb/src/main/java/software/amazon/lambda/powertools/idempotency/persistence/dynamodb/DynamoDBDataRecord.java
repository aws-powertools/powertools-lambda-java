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

package software.amazon.lambda.powertools.idempotency.persistence.dynamodb;

import java.util.Objects;
import java.util.OptionalLong;
import software.amazon.lambda.powertools.idempotency.persistence.DataRecord;

/**
 * {@link DataRecord} read from a DynamoDB table with a composite primary key.
 * <p>
 * The idempotency key of the record is the sort key value, as everywhere else in the library. The partition key value
 * is only kept to fully identify the DynamoDB item in messages.
 */
class DynamoDBDataRecord extends DataRecord {
    private final String partitionKey;

    DynamoDBDataRecord(String partitionKey, String sortKey, Status status, long expiryTimestamp, String responseData,
                       String payloadHash, OptionalLong inProgressExpiryTimestamp) {
        super(sortKey, status, expiryTimestamp, responseData, payloadHash, inProgressExpiryTimestamp);
        this.partitionKey = partitionKey;
    }

    @Override
    public String describeKey() {
        return partitionKey + " and sort key: " + getIdempotencyKey();
    }

    @Override
    public boolean equals(Object o) {
        // super.equals guarantees that both objects have the same class
        return super.equals(o) && Objects.equals(partitionKey, ((DynamoDBDataRecord) o).partitionKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), partitionKey);
    }

    @Override
    public String toString() {
        return "DynamoDBDataRecord{" +
                "partitionKey='" + partitionKey + '\'' +
                ", record=" + super.toString() +
                '}';
    }
}
