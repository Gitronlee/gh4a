package com.gh4a.fragment;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;

import com.gh4a.R;
import com.gh4a.utils.DeviceFlowAuth;
import com.gh4a.utils.IntentUtils;

/**
 * Shows the one-time user code of the OAuth device flow together with a button
 * opening the GitHub verification page.
 */
public class DeviceCodeFragment extends DialogFragment {
    public interface ParentCallback {
        void onDeviceFlowCanceled();
    }

    public static final String TAG = "device_code";

    private static final String ARG_USER_CODE = "user_code";
    private static final String ARG_VERIFICATION_URI = "verification_uri";

    public static DeviceCodeFragment newInstance(String userCode, String verificationUri) {
        Bundle args = new Bundle();
        args.putString(ARG_USER_CODE, userCode);
        args.putString(ARG_VERIFICATION_URI,
                verificationUri != null ? verificationUri : DeviceFlowAuth.VERIFICATION_URI);
        DeviceCodeFragment fragment = new DeviceCodeFragment();
        fragment.setArguments(args);
        fragment.setCancelable(false);
        return fragment;
    }

    private ParentCallback getParentCallback() {
        Context context = getActivity();
        if (!(context instanceof ParentCallback)) {
            throw new IllegalArgumentException("Activity must implement ParentCallback");
        }
        return (ParentCallback) context;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        Bundle args = requireArguments();
        final String userCode = args.getString(ARG_USER_CODE);
        final String verificationUri = args.getString(ARG_VERIFICATION_URI);

        LayoutInflater inflater = LayoutInflater.from(getActivity());
        View view = inflater.inflate(R.layout.device_login_dialog, null);

        TextView codeView = view.findViewById(R.id.device_code);
        codeView.setText(userCode);

        view.findViewById(R.id.open_browser).setOnClickListener(v ->
                openBrowser(verificationUri, userCode));
        view.findViewById(R.id.copy_code).setOnClickListener(v -> copyCode(userCode));
        view.findViewById(R.id.cancel).setOnClickListener(v -> {
            getParentCallback().onDeviceFlowCanceled();
            dismissAllowingStateLoss();
        });

        return new AlertDialog.Builder(getActivity())
                .setTitle(R.string.device_login_title)
                .setView(view)
                .create();
    }

    private void openBrowser(String verificationUri, String userCode) {
        Uri uri = Uri.parse(verificationUri)
                .buildUpon()
                .appendQueryParameter("user_code", userCode)
                .build();
        IntentUtils.openInCustomTabOrBrowser(getActivity(), uri);
    }

    private void copyCode(String userCode) {
        Context context = getActivity();
        if (context == null) {
            return;
        }
        ClipboardManager clipboard =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(
                    context.getString(R.string.device_login_code_label), userCode));
            Toast.makeText(context, R.string.device_login_copied, Toast.LENGTH_SHORT).show();
        }
    }
}
