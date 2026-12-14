package com.gh4a.utils;

import androidx.annotation.NonNull;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

import io.reactivex.Single;
import io.reactivex.schedulers.Schedulers;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Implementation of GitHub's OAuth Device Flow
 * (https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow),
 * i.e. the same mechanism used by {@code gh auth login --web}.
 *
 * Unlike the redirect-based OAuth flow this does not need a client secret nor a redirect URI,
 * and the user does not need to sign out of GitHub in their browser first.
 */
public class DeviceFlowAuth {
    private static final String DEVICE_CODE_URL = "https://github.com/login/device/code";
    private static final String ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token";

    private static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code";

    /**
     * Public client ID of the GitHub CLI, which is enabled for the device flow.
     * Used when no own client ID was configured at build time.
     */
    public static final String DEFAULT_CLIENT_ID = "178c6fc778ccc68e1d6a";

    public static final String VERIFICATION_URI = "https://github.com/login/device";

    /**
     * Returns the configured client ID, falling back to the public one of the GitHub CLI
     * when not set, so that device flow login works without any build time configuration.
     */
    public static String resolveClientId(String configuredClientId) {
        return configuredClientId != null && !configuredClientId.isEmpty()
                ? configuredClientId : DEFAULT_CLIENT_ID;
    }

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    public static class DeviceCode {
        public final String deviceCode;
        public final String userCode;
        public final String verificationUri;
        public final int interval;
        public final int expiresIn;

        DeviceCode(String deviceCode, String userCode, String verificationUri,
                int interval, int expiresIn) {
            this.deviceCode = deviceCode;
            this.userCode = userCode;
            this.verificationUri = verificationUri;
            this.interval = interval;
            this.expiresIn = expiresIn;
        }
    }

    public static class AuthException extends IOException {
        private static final long serialVersionUID = 1L;

        public final String errorCode;

        AuthException(@NonNull String errorCode, String description) {
            super(description != null && !description.isEmpty()
                    ? description : errorCode);
            this.errorCode = errorCode;
        }
    }

    /**
     * Requests a device and user code pair. The returned {@link DeviceCode#userCode} has to be
     * entered by the user at {@link DeviceCode#verificationUri}.
     */
    public static Single<DeviceCode> requestDeviceCode(String clientId, String scope) {
        return Single.fromCallable(() -> {
            FormBody body = new FormBody.Builder()
                    .add("client_id", clientId)
                    .add("scope", normalizeScope(scope))
                    .build();
            JSONObject json = post(DEVICE_CODE_URL, body);
            String deviceCode = json.optString("device_code");
            String userCode = json.optString("user_code");
            if (deviceCode.isEmpty() || userCode.isEmpty()) {
                throw new AuthException(json.optString("error", "invalid_response"),
                        json.optString("error_description"));
            }
            return new DeviceCode(deviceCode, userCode,
                    json.optString("verification_uri", VERIFICATION_URI),
                    json.optInt("interval", 5),
                    json.optInt("expires_in", 900));
        }).subscribeOn(Schedulers.io());
    }

    /**
     * Polls the token endpoint until the user approved the login in the browser.
     * Emits the access token or an {@link AuthException} if the flow failed or expired.
     * Polling stops as soon as the returned {@code Single} is disposed.
     */
    public static Single<String> pollForToken(String clientId, String deviceCode,
            int interval, int expiresIn) {
        return Single.<String>create(emitter -> {
            final long deadline = System.currentTimeMillis() + Math.max(expiresIn, 1) * 1000L;
            int currentInterval = Math.max(interval, 5);

            while (!emitter.isDisposed()) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    emitter.tryOnError(new AuthException("expired_token",
                            "The device code has expired"));
                    return;
                }

                try {
                    Thread.sleep(Math.min(currentInterval * 1000L, remaining));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (emitter.isDisposed()) {
                    return;
                }

                JSONObject json;
                try {
                    json = postToken(clientId, deviceCode);
                } catch (IOException e) {
                    emitter.tryOnError(e);
                    return;
                }

                String error = json.optString("error");
                if (error.isEmpty()) {
                    String token = json.optString("access_token");
                    if (token.isEmpty()) {
                        emitter.tryOnError(new AuthException("invalid_response",
                                "Token response did not contain an access token"));
                    } else {
                        emitter.onSuccess(token);
                    }
                    return;
                }

                switch (error) {
                    case "authorization_pending":
                        break;
                    case "slow_down":
                        currentInterval += 5;
                        break;
                    case "access_denied":
                    case "expired_token":
                        emitter.tryOnError(new AuthException(error,
                                json.optString("error_description")));
                        return;
                    default:
                        emitter.tryOnError(new AuthException(error,
                                json.optString("error_description")));
                        return;
                }
            }
        }).subscribeOn(Schedulers.io());
    }

    private static String normalizeScope(String scope) {
        // The scope list used by the app is comma-separated, the OAuth API expects
        // space-separated scopes.
        return scope != null ? scope.replace(',', ' ').trim() : "";
    }

    private static JSONObject postToken(String clientId, String deviceCode) throws IOException {
        FormBody body = new FormBody.Builder()
                .add("client_id", clientId)
                .add("device_code", deviceCode)
                .add("grant_type", GRANT_TYPE)
                .build();
        return post(ACCESS_TOKEN_URL, body);
    }

    private static JSONObject post(String url, RequestBody body) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .post(body)
                .build();
        try (Response response = CLIENT.newCall(request).execute()) {
            ResponseBody responseBody = response.body();
            String content = responseBody != null ? responseBody.string() : "";
            try {
                return new JSONObject(content);
            } catch (JSONException e) {
                throw new IOException("Unexpected response from " + url
                        + " (HTTP " + response.code() + ")", e);
            }
        }
    }
}
