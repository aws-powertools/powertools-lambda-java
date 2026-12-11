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

package software.amazon.lambda.powertools.parameters.appconfig;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.appconfigdata.AppConfigDataClient;
import software.amazon.awssdk.services.appconfigdata.model.BadRequestException;
import software.amazon.awssdk.services.appconfigdata.model.GetLatestConfigurationRequest;
import software.amazon.awssdk.services.appconfigdata.model.GetLatestConfigurationResponse;
import software.amazon.awssdk.services.appconfigdata.model.StartConfigurationSessionRequest;
import software.amazon.lambda.powertools.parameters.BaseProvider;
import software.amazon.lambda.powertools.parameters.ParamProvider;
import software.amazon.lambda.powertools.parameters.cache.CacheManager;
import software.amazon.lambda.powertools.parameters.transform.TransformationManager;

/**
 * Implements a {@link ParamProvider} on top of the AppConfig service. AppConfig provides
 * a mechanism to retrieve and update configuration of applications over time.
 * AppConfig requires the user to create an application, environment, and configuration profile.
 * The configuration profile's value can then be retrieved, by key name, through this provider.
 * <p>
 * Because AppConfig is designed to handle rollouts of configuration over time, we must first
 * establish a session for each key we wish to retrieve, and then poll the session for the latest
 * value when the user re-requests it. This means we must hold a keyed set of session tokens
 * and values.
 * <p>
 * AppConfig sessions do not live forever: a session token expires when it has not been used for a while
 * (or when the service otherwise rejects it). When that happens, the provider transparently starts a fresh
 * session for the key, so that long-running environments (Provisioned Concurrency, SnapStart, ...) keep
 * retrieving values.
 *
 * @see <a href="https://docs.powertools.aws.dev/lambda/java/utilities/parameters/">Parameters provider documentation</a>
 * @see <a href="https://docs.aws.amazon.com/appconfig/latest/userguide/appconfig-working.html">AppConfig documentation</a>
 */
public class AppConfigProvider extends BaseProvider {

    private final AppConfigDataClient client;
    private final String application;
    private final String environment;
    private final Map<String, EstablishedSession> establishedSessions = new ConcurrentHashMap<>();

    AppConfigProvider(CacheManager cacheManager, TransformationManager transformationManager,
            AppConfigDataClient client, String environment, String application) {
        super(cacheManager, transformationManager);
        this.client = client;
        this.application = application;
        this.environment = environment;
    }

    /**
     * Create a builder that can be used to configure and create a {@link AppConfigProvider}.
     *
     * @return a new instance of {@link AppConfigProviderBuilder}
     */
    public static AppConfigProviderBuilder builder() {
        return new AppConfigProviderBuilder();
    }

    /**
     * Retrieve the parameter value from the AppConfig parameter store.<br />
     *
     * @param key key of the parameter. This ties back to AppConfig's 'profile' concept
     * @return the value of the parameter identified by the key
     */
    @Override
    protected String getValue(String key) {
        EstablishedSession establishedSession = establishedSessions.getOrDefault(key, null);
        try {
            return getConfiguration(key, establishedSession);
        } catch (BadRequestException e) {
            if (establishedSession == null) {
                // The token has just been issued by startConfigurationSession, so there is no stale session to recover from.
                throw e;
            }
            // AppConfig rejected the token of the session we cached for this key: the session has expired or is
            // no longer valid. Forget it and start a fresh session, so that this and subsequent calls keep working.
            establishedSessions.remove(key, establishedSession);
            return getConfiguration(key, null);
        }
    }

    /**
     * Poll AppConfig for the latest configuration of the given key, using the session we already established for
     * that key if there is one, or starting a new configuration session otherwise.
     *
     * @param key                key of the parameter. This ties back to AppConfig's 'profile' concept
     * @param establishedSession the session previously established for the key, or null to start a new session
     * @return the value of the parameter identified by the key
     */
    private String getConfiguration(String key, EstablishedSession establishedSession) {
        // Start a configuration session if we don't already have one for the key requested
        // so that we can the initial token. If we already have a session, we can take
        // the next request token from there.
        String sessionToken = establishedSession != null ? establishedSession.nextSessionToken
                : client.startConfigurationSession(StartConfigurationSessionRequest.builder()
                        .applicationIdentifier(this.application)
                        .environmentIdentifier(this.environment)
                        .configurationProfileIdentifier(key)
                        .build())
                        .initialConfigurationToken();

        // Get the configuration using the token
        GetLatestConfigurationResponse response = client.getLatestConfiguration(GetLatestConfigurationRequest.builder()
                .configurationToken(sessionToken)
                .build());

        // Get the next session token we'll use next time we are asked for this key
        String nextSessionToken = response.nextPollConfigurationToken();

        // Get the value of the key. Note that AppConfig will return an empty value if the configuration has not changed
        // since we last asked for it in this session - in this case we return the value we stashed at last request.
        // https://docs.aws.amazon.com/appconfig/latest/userguide/appconfig-code-samples-using-API-read-configuration.html
        SdkBytes configFromApi = response.configuration();
        String value;
        if (configFromApi != null && configFromApi.asByteArray().length != 0) {
            value = configFromApi.asUtf8String();
        } else if (establishedSession != null) {
            value = establishedSession.lastConfigurationValue;
        } else {
            value = null;
        }
        // Update the cache so we can get the next value later
        establishedSessions.put(key, new EstablishedSession(nextSessionToken, value));

        return value;
    }

    @Override
    protected Map<String, String> getMultipleValues(String path) {
        // Retrieving multiple values is not supported with the AppConfig provider.
        throw new RuntimeException(
                "Retrieving multiple parameter values is not supported with the AWS App Config Provider");
    }

    private static final class EstablishedSession {
        private final String nextSessionToken;
        private final String lastConfigurationValue;

        private EstablishedSession(String nextSessionToken, String value) {
            this.nextSessionToken = nextSessionToken;
            this.lastConfigurationValue = value;
        }
    }

}
