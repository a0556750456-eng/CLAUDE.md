# App lock — manifest entries (now in this overlay)

`app/src/main/AndroidManifest.xml` in this overlay is the branch
manifest plus the entries below (and the NFC / remote-control / FCM
entries). Strings are in `res/values/app_lock_strings.xml`.

```xml
<activity
    android:name=".AppLockGateActivity"
    android:exported="false"
    android:excludeFromRecents="true"
    android:launchMode="singleTop"
    android:theme="@android:style/Theme.Material.Light.NoActionBar" />

<service
    android:name=".AppLockAccessibilityService"
    android:exported="true"
    android:label="@string/app_lock_accessibility_label"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService" />
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/app_lock_accessibility" />
</service>
```

Strings `app_lock_accessibility_label` ("מנעול — נעילת אפליקציות")
and `app_lock_accessibility_description` (explains it watches which app
is in front to lock selected apps, reads no screen content) are defined
in `res/values/app_lock_strings.xml`. The gate uses the app's real
theme (`@android:style/Theme.Material.Light.NoActionBar`; there is no
`Theme.Manul`). QUERY_ALL_PACKAGES / launcher visibility must
already cover listing launchable apps, as other pickers rely on it.

Device test: set password, enable, pick an app, enable the new
accessibility service, open the app (gate), wrong password, correct
password, reopen within 5 minutes (no gate), relock-all, cancel goes
home, switch off releases immediately, remove password turns lock off.
