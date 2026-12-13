package com.manul.lock;

import android.accounts.AccountManager;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private ScrollView screen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("manul", MODE_PRIVATE);
        applySelfProtection();
        screen = new ScrollView(this);
        screen.setFillViewport(true);
        showOnboarding();
    }

    private void applySelfProtection() {
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        ComponentName admin = new ComponentName(this, ManulDeviceAdminReceiver.class);
        if (dpm.isDeviceOwnerApp(getPackageName()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            dpm.setUninstallBlocked(admin, getPackageName(), true);
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(20), dp(20), dp(20));
        return layout;
    }

    private TextView title(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(24);
        view.setTextColor(0xFFF8FAFC);
        view.setPadding(0, 0, 0, dp(12));
        return view;
    }

    private void showOnboarding() {
        if (prefs.getBoolean("onboarding_done", false)) {
            showHome();
            return;
        }
        LinearLayout layout = column();
        layout.addView(title("מנעול"));
        layout.addView(text("Stage 1 setup"));
        layout.addView(text("1. Welcome"));
        layout.addView(text("Independent vector lock and shield protection."));
        layout.addView(text("2. AccountManager check"));
        int accounts = AccountManager.get(this).getAccounts().length;
        layout.addView(text(accounts == 0
            ? "No accounts detected. Safe to continue."
            : accounts + " account(s) detected. Temporarily remove Google accounts before enabling Device Owner."));
        layout.addView(text("3. Wireless ADB"));
        layout.addView(text("adb pair IP:pair-port\nadb connect IP:5555\nadb shell dpm set-device-owner com.manul.lock/.ManulDeviceAdminReceiver"));
        layout.addView(text("4. Automatic self-protection"));
        layout.addView(text("Uninstall protection activates automatically when Device Owner is enabled."));
        layout.addView(button("Finish", new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.edit().putBoolean("onboarding_done", true).apply();
                showHome();
            }
        }));
        screen.removeAllViews();
        screen.addView(layout);
        setContentView(screen);
    }

    private void showHome() {
        LinearLayout layout = column();
        layout.addView(title("מנעול"));
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        boolean owner = dpm.isDeviceOwnerApp(getPackageName());
        layout.addView(text(owner ? "PROTECTION STATUS: ACTIVE" : "PROTECTION STATUS: DEVICE OWNER NOT ENABLED"));
        layout.addView(button("Settings", new View.OnClickListener() {
            @Override public void onClick(View v) { showSettings(); }
        }));
        layout.addView(button("App Center", new View.OnClickListener() {
            @Override public void onClick(View v) { showAppCenter(); }
        }));
        layout.addView(button("Info ⓘ", new View.OnClickListener() {
            @Override public void onClick(View v) { showInfo(); }
        }));
        screen.removeAllViews();
        screen.addView(layout);
        setContentView(screen);
    }

    private void showSettings() {
        LinearLayout layout = column();
        layout.addView(title("Settings"));
        layout.addView(setting("Use Checkboxes instead of Switches",
            prefs.getBoolean("checkbox_mode", false),
            new CompoundListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                    prefs.edit().putBoolean("checkbox_mode", isChecked).apply();
                }
            }));
        layout.addView(setting("Wi-Fi Lock", false, null));
        layout.addView(setting("External Media Block", false, null));
        layout.addView(setting("Developer Options & ADB Block", false, null));
        layout.addView(setting("Safe Mode Boot Block", false, null));
        layout.addView(button("Back", new View.OnClickListener() {
            @Override public void onClick(View v) { showHome(); }
        }));
        screen.removeAllViews();
        screen.addView(layout);
        setContentView(screen);
    }

    private void showAppCenter() {
        LinearLayout layout = column();
        layout.addView(title("App Center"));
        layout.addView(text("No restrictions are enabled in Stage 1."));
        layout.addView(text("App management features arrive in Stage 6."));
        layout.addView(button("Back", new View.OnClickListener() {
            @Override public void onClick(View v) { showHome(); }
        }));
        screen.removeAllViews();
        screen.addView(layout);
        setContentView(screen);
    }

    private void showInfo() {
        LinearLayout layout = column();
        layout.addView(title("Manul 0.1.0"));
        layout.addView(text("Protection core and onboarding"));
        layout.addView(text("Package: com.manul.lock"));
        layout.addView(text("English / עברית"));
        layout.addView(button("Close", new View.OnClickListener() {
            @Override public void onClick(View v) { showHome(); }
        }));
        screen.removeAllViews();
        screen.addView(layout);
        setContentView(screen);
    }

    private TextView text(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(16);
        view.setTextColor(0xFFE2E8F0);
        view.setPadding(0, dp(6), 0, dp(6));
        view.setMovementMethod(new ScrollingMovementMethod());
        return view;
    }

    private android.widget.Button button(String label, View.OnClickListener listener) {
        android.widget.Button button = new android.widget.Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setFocusable(true);
        button.setOnClickListener(listener);
        return button;
    }

    private View setting(String label, boolean checked, CompoundListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(0xFFE2E8F0);
        text.setTextSize(16);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Switch control = new Switch(this);
        control.setChecked(checked);
        control.setFocusable(true);
        control.setOnCheckedChangeListener(listener == null ? null :
            new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                    listener.onCheckedChanged(buttonView, isChecked);
                }
            });
        row.addView(text);
        row.addView(control);
        return row;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    interface CompoundListener {
        void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked);
    }
}
