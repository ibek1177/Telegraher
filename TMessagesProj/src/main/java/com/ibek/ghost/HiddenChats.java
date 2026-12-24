package com.ibek.ghost;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Скрытые чаты: пропадают из всех списков и не присылают уведомлений.
 * Открываются долгим нажатием на «Контакты» в боковом меню → PIN или отпечаток.
 * Забыл PIN → подтверждение блокировкой телефона → новый PIN.
 */
public class HiddenChats {

    private static final String PREFS = "ghost_hidden";
    public static final int REQUEST_DEVICE_CREDENTIAL = 77301;

    /** account → набор dialogId */
    private static final ConcurrentHashMap<Integer, Set<Long>> hidden = new ConcurrentHashMap<>();

    private static Runnable pendingCredentialSuccess;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Set<Long> set(int account) {
        Set<Long> s = hidden.get(account);
        if (s == null) {
            s = java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
            Set<String> stored = prefs().getStringSet("ids_" + account, null);
            if (stored != null) {
                for (String v : stored) {
                    try {
                        s.add(Long.parseLong(v));
                    } catch (Exception ignore) {
                    }
                }
            }
            hidden.put(account, s);
        }
        return s;
    }

    private static void persist(int account) {
        HashSet<String> out = new HashSet<>();
        for (Long id : set(account)) {
            out.add(String.valueOf(id));
        }
        prefs().edit().putStringSet("ids_" + account, out).apply();
    }

    public static boolean isHidden(int account, long dialogId) {
        return dialogId != 0 && set(account).contains(dialogId);
    }

    public static java.util.ArrayList<Long> list(int account) {
        return new java.util.ArrayList<>(set(account));
    }

    public static void hide(int account, long dialogId) {
        set(account).add(dialogId);
        persist(account);
        refresh(account);
        // убрать уже показанные уведомления этого чата
        try {
            org.telegram.messenger.NotificationsController.getInstance(account).removeNotificationsForDialog(dialogId);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public static void unhide(int account, long dialogId) {
        set(account).remove(dialogId);
        persist(account);
        refresh(account);
    }

    private static void refresh(int account) {
        // Rebuild folder badges even if the dialog's read state hasn't changed.
        org.telegram.messenger.MessagesStorage storage = org.telegram.messenger.MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> storage.resetAllUnreadCounters(false));
        AndroidUtilities.runOnUIThread(() -> {
            MessagesController.getInstance(account).sortDialogs(null);
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload);
        });
    }

    // ---------------- PIN ----------------

    public static boolean hasPin() {
        return prefs().getString("pin_hash", null) != null;
    }

    private static String hash(String pin, String salt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
            return Utilities.bytesToHex(d);
        } catch (Exception e) {
            return pin;
        }
    }

    public static void setPin(String pin) {
        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String salt = Utilities.bytesToHex(saltBytes);
        prefs().edit().putString("pin_salt", salt).putString("pin_hash", hash(pin, salt)).apply();
    }

    public static boolean checkPin(String pin) {
        String salt = prefs().getString("pin_salt", "");
        String h = prefs().getString("pin_hash", null);
        return h != null && h.equals(hash(pin, salt));
    }

    public static boolean fingerprintEnabled() {
        return prefs().getBoolean("fingerprint", true);
    }

    public static void setFingerprintEnabled(boolean v) {
        prefs().edit().putBoolean("fingerprint", v).apply();
    }

    public static boolean fingerprintAvailable(Context context) {
        if (Build.VERSION.SDK_INT < 28) {
            return false;
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.hardware.biometrics.BiometricManager bm = context.getSystemService(android.hardware.biometrics.BiometricManager.class);
                return bm != null && bm.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
            }
            return context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_FINGERPRINT);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------- Открытие ----------------

    /** Вызывается по долгому нажатию «Контакты»: спросить PIN/отпечаток и открыть скрытые чаты */
    public static void open(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Runnable openList = () -> fragment.presentFragment(new HiddenChatsActivity());
        if (!hasPin()) {
            askNewPin(fragment, openList);
            return;
        }
        if (fingerprintEnabled() && fingerprintAvailable(fragment.getParentActivity())) {
            showBiometric(fragment.getParentActivity(), openList, () -> askPin(fragment, openList));
        } else {
            askPin(fragment, openList);
        }
    }

    private static EditTextBoldCursor pinField(Context context, int hintRes) {
        EditTextBoldCursor et = new EditTextBoldCursor(context);
        et.setHint(LocaleController.getString(hintRes));
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        et.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 22);
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setCursorSize(AndroidUtilities.dp(20));
        et.setCursorWidth(1.5f);
        return et;
    }

    private static LinearLayout box(Context context) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(24);
        box.setPadding(pad, AndroidUtilities.dp(8), pad, 0);
        return box;
    }

    private static void focus(EditTextBoldCursor et) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                et.requestFocus();
                AndroidUtilities.showKeyboard(et);
            } catch (Throwable ignore) {
            }
        }, 200);
    }

    /** Задать новый PIN (два раза). onDone вызывается после сохранения. */
    public static void askNewPin(BaseFragment fragment, Runnable onDone) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        LinearLayout box = box(context);
        EditTextBoldCursor first = pinField(context, R.string.GhostHiddenPinNew);
        EditTextBoldCursor second = pinField(context, R.string.GhostHiddenPinRepeat);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = AndroidUtilities.dp(8);
        box.addView(first, lp);
        box.addView(second, lp);

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle(LocaleController.getString(R.string.GhostHiddenPinSetTitle));
        b.setMessage(LocaleController.getString(R.string.GhostHiddenPinSetInfo));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
            String a = first.getText() == null ? "" : first.getText().toString();
            String c = second.getText() == null ? "" : second.getText().toString();
            if (a.length() < 4) {
                Toast.makeText(context, LocaleController.getString(R.string.GhostHiddenPinShort), Toast.LENGTH_SHORT).show();
                return;
            }
            if (!a.equals(c)) {
                Toast.makeText(context, LocaleController.getString(R.string.GhostHiddenPinMismatch), Toast.LENGTH_SHORT).show();
                return;
            }
            setPin(a);
            Toast.makeText(context, LocaleController.getString(R.string.GhostHiddenPinSaved), Toast.LENGTH_SHORT).show();
            if (onDone != null) {
                onDone.run();
            }
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        fragment.showDialog(b.create());
        focus(first);
    }

    private static void askPin(BaseFragment fragment, Runnable onSuccess) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        LinearLayout box = box(context);
        EditTextBoldCursor et = pinField(context, R.string.GhostHiddenPinEnter);
        box.addView(et, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle(LocaleController.getString(R.string.GhostHiddenTitle));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> {
            String pin = et.getText() == null ? "" : et.getText().toString();
            if (checkPin(pin)) {
                onSuccess.run();
            } else {
                Toast.makeText(context, LocaleController.getString(R.string.GhostHiddenPinWrong), Toast.LENGTH_SHORT).show();
            }
        });
        b.setNeutralButton(LocaleController.getString(R.string.GhostHiddenPinForgot), (d, w) -> resetWithDeviceLock(fragment, onSuccess));
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        fragment.showDialog(b.create());
        focus(et);
    }

    /** Забыл PIN: подтвердить блокировкой телефона и задать новый */
    public static void resetWithDeviceLock(BaseFragment fragment, Runnable afterNewPin) {
        Activity activity = fragment.getParentActivity();
        if (activity == null) {
            return;
        }
        Runnable onConfirmed = () -> askNewPin(fragment, afterNewPin);
        KeyguardManager km = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !(Build.VERSION.SDK_INT >= 23 ? km.isDeviceSecure() : km.isKeyguardSecure())) {
            AlertDialog.Builder b = new AlertDialog.Builder(activity);
            b.setTitle(LocaleController.getString(R.string.GhostHiddenPinForgot));
            b.setMessage(LocaleController.getString(R.string.GhostHiddenNoDeviceLock));
            b.setPositiveButton(LocaleController.getString(R.string.OK), null);
            fragment.showDialog(b.create());
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                android.hardware.biometrics.BiometricPrompt.Builder pb = new android.hardware.biometrics.BiometricPrompt.Builder(activity)
                        .setTitle(LocaleController.getString(R.string.GhostHiddenPinForgot))
                        .setDescription(LocaleController.getString(R.string.GhostHiddenConfirmDevice));
                if (Build.VERSION.SDK_INT >= 30) {
                    pb.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                            | android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK);
                } else {
                    pb.setDeviceCredentialAllowed(true);
                }
                pb.build().authenticate(new CancellationSignal(), activity.getMainExecutor(), new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                        AndroidUtilities.runOnUIThread(onConfirmed);
                    }
                });
                return;
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        // Android 9 и ниже — системный экран подтверждения
        Intent intent = km.createConfirmDeviceCredentialIntent(
                LocaleController.getString(R.string.GhostHiddenPinForgot),
                LocaleController.getString(R.string.GhostHiddenConfirmDevice));
        if (intent != null) {
            pendingCredentialSuccess = onConfirmed;
            activity.startActivityForResult(intent, REQUEST_DEVICE_CREDENTIAL);
        }
    }

    /** Из LaunchActivity.onActivityResult. true — результат наш. */
    public static boolean onActivityResult(int requestCode, int resultCode) {
        if (requestCode != REQUEST_DEVICE_CREDENTIAL) {
            return false;
        }
        Runnable r = pendingCredentialSuccess;
        pendingCredentialSuccess = null;
        if (resultCode == Activity.RESULT_OK && r != null) {
            AndroidUtilities.runOnUIThread(r);
        }
        return true;
    }

    private static void showBiometric(Activity activity, Runnable onSuccess, Runnable usePin) {
        if (Build.VERSION.SDK_INT < 28) {
            usePin.run();
            return;
        }
        try {
            android.hardware.biometrics.BiometricPrompt prompt = new android.hardware.biometrics.BiometricPrompt.Builder(activity)
                    .setTitle(LocaleController.getString(R.string.GhostHiddenTitle))
                    .setDescription(LocaleController.getString(R.string.GhostHiddenFingerprintInfo))
                    .setNegativeButton(LocaleController.getString(R.string.GhostHiddenUsePin), activity.getMainExecutor(), (d, w) -> AndroidUtilities.runOnUIThread(usePin))
                    .build();
            prompt.authenticate(new CancellationSignal(), activity.getMainExecutor(), new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                    AndroidUtilities.runOnUIThread(onSuccess);
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    // Закрыли окно / много попыток — даём ввести PIN, кроме явной отмены пользователем
                    if (errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT
                            || errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT
                            || errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE
                            || errorCode == android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS) {
                        AndroidUtilities.runOnUIThread(usePin);
                    }
                }
            });
        } catch (Exception e) {
            FileLog.e(e);
            usePin.run();
        }
    }
}
