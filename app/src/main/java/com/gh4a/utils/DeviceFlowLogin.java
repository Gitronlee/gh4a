package com.gh4a.utils;

import android.app.Activity;
import android.net.Uri;
import android.util.Pair;
import android.widget.Toast;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.gh4a.R;
import com.gh4a.ServiceFactory;
import com.gh4a.fragment.DeviceCodeFragment;
import com.meisolsson.githubsdk.model.User;
import com.meisolsson.githubsdk.service.users.UserService;

import io.reactivex.Single;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;

/**
 * Drives a complete OAuth device flow login: requests the user code, shows it to the user,
 * opens the verification page in the browser, polls for the token and finally resolves the
 * logged in {@link User}.
 */
public class DeviceFlowLogin {
    public interface Callback {
        void onDeviceFlowLoginFinished(String token, User user);

        void onDeviceFlowLoginFailed(Throwable error);
    }

    private DeviceFlowLogin() {
    }

    /**
     * Starts the device flow. The returned {@link Disposable} should be disposed when the
     * login is canceled or the activity is destroyed.
     */
    public static Disposable start(FragmentActivity activity, String clientId,
            String scopes, Callback callback) {
        return DeviceFlowAuth.requestDeviceCode(clientId, scopes)
                .flatMap(code -> {
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            return;
                        }
                        DeviceCodeFragment.newInstance(code.userCode, code.verificationUri)
                                .show(activity.getSupportFragmentManager(),
                                        DeviceCodeFragment.TAG);
                        IntentUtils.openInCustomTabOrBrowser(activity, buildVerificationUri(
                                code.verificationUri, code.userCode));
                    });
                    return DeviceFlowAuth.pollForToken(clientId, code.deviceCode,
                            code.interval, code.expiresIn);
                })
                .flatMap(token -> {
                    UserService userService = ServiceFactory.get(UserService.class, true,
                            null, token, null);
                    Single<User> userSingle = userService.getUser()
                            .map(ApiHelpers::throwOnFailure);
                    return Single.zip(Single.just(token), userSingle, Pair::create);
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(pair -> {
                    dismissCodeDialog(activity);
                    callback.onDeviceFlowLoginFinished(pair.first, pair.second);
                }, error -> {
                    dismissCodeDialog(activity);
                    callback.onDeviceFlowLoginFailed(error);
                });
    }

    private static Uri buildVerificationUri(String baseUri, String userCode) {
        return Uri.parse(baseUri)
                .buildUpon()
                .appendQueryParameter("user_code", userCode)
                .build();
    }

    public static void dismissCodeDialog(FragmentActivity activity) {
        Fragment fragment = activity.getSupportFragmentManager()
                .findFragmentByTag(DeviceCodeFragment.TAG);
        if (fragment instanceof DeviceCodeFragment) {
            ((DeviceCodeFragment) fragment).dismissAllowingStateLoss();
        }
    }

    public static void showFailure(Activity activity, Throwable error) {
        if (error instanceof DeviceFlowAuth.AuthException) {
            String errorCode = ((DeviceFlowAuth.AuthException) error).errorCode;
            if ("expired_token".equals(errorCode)) {
                Toast.makeText(activity, R.string.device_login_expired, Toast.LENGTH_LONG).show();
                return;
            } else if ("access_denied".equals(errorCode)) {
                Toast.makeText(activity, R.string.device_login_denied, Toast.LENGTH_LONG).show();
                return;
            }
        }
        String message = error.getMessage();
        Toast.makeText(activity, message != null ? message : activity.getString(R.string.login_failed),
                Toast.LENGTH_LONG).show();
    }
}
