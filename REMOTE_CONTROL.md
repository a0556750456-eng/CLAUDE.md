# שליטה מרחוק לפי בקשה (on-demand)

מסך + מגע מרחוק ב־WebRTC, רק אחרי consent מפורש במכשיר המנוהל בכל סשן.
אין polling קבוע ואין רקע כבד: בקשה מגיעה בערוץ הפקודות הקיים של Supabase,
וכל עבודת השליטה (signaling, לכידת מסך, peer connection, foreground service)
קיימת רק בין האישור לניתוק. שיקוף ההגדרות לא השתנה.

## זרימה

1. מנהל מאושר לוחץ "בקשת שליטה מרחוק" בטאב שליטה. נוצרת שורת session
   (`REQUESTED`, תפוגת consent של 60 שניות) ונשלחת פקודת
   `remote_control_request` בערוץ `remote_commands` הקיים.
2. המכשיר המנוהל מציג התראת consent בעדיפות גבוהה (full-screen intent
   כבקשה; Android 14+ עשוי להוריד אותה ל־heads-up) ופותח את
   `RemoteControlConsentActivity`: מי מבקש, לכמה זמן, מה יקרה.
   דחייה / סגירה / פקיעת 60 שניות = סיום הבקשה. אין "זכור אישור".
3. אישור במסך ה־consent פותח גם את דיאלוג ה־MediaProjection של Android.
   סירוב שם = דחייה. רק אחרי שני האישורים מתחיל `RemoteControlService`
   (foreground, סוג `mediaProjection`) עם התראה קבועה וכפתור ניתוק.
4. WebRTC: המכשיר המנוהל שולח offer + data channel בשם `control`, המנהל
   עונה ומציג את המסך. SDP/ICE עוברים דרך טבלאות signaling ב־Supabase
   רק בזמן ההקמה (poll של שנייה אחת, עד חיבור ICE או timeout של 60 שניות);
   אחרי החיבור מגע/ping/ניתוק עוברים peer-to-peer וה־polling נפסק.
5. מגע מוזרק דרך `RemoteControlAccessibilityService` בלבד, ורק כש
   `RemoteControlManager.isInputAllowed()` — סשן מאושר, מחובר ולא פג.
   בלי שירות הנגישות הסשן הוא צפייה בלבד.

## מגבלות וניתוק

- מקסימום 10 דקות לסשן (נחתך גם בצד המנוהל), ספירה לאחור בשני הצדדים.
- ניתוק מיידי: כפתור בהתראה, כרטיס במסך הניהול של המכשיר המנוהל,
  כפתור ניתוק אצל המנהל, יציאה מטאב השליטה, התנתקות, עצירת שירות הניהול.
- ניתוק אוטומטי: תום זמן, idle של 60 שניות בלי ping מהמנהל, כשל ICE
  (עם grace של 15 שניות ל־disconnected), עצירת MediaProjection מהמערכת,
  timeout הקמה של 60 שניות.
- סשן אחד בכל פעם; בקשה שנייה נדחית. אירועי מגע מוגבלים בקצב ובטווח
  קואורדינטות, ופעולות גלובליות מוגבלות ל־back/home/recents/notifications.
- לכידה: עד 1280px רוחב, 15fps — חיסכון בסוללה וברוחב פס.

## מה עוד צריך לפני שזה עובד במכשיר

1. **מיגרציה 013 לא הוחלה.** `supabase/migrations/013_remote_control_sessions.sql`
   יוצרת טבלאות signaling + RLS. החלה דורשת אישור מפורש (כמו 007–012).
   עד אז בקשת שליטה נכשלת נקי ביצירת ה־session ושיקוף ההגדרות לא מושפע.
2. **Manifest** — נוסף ל־`app/src/main/AndroidManifest.xml` ב־overlay זה
   (עותק של מניפסט הענף + התוספות שלמטה, יחד עם app lock / NFC / FCM):

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
<uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />

<activity
    android:name=".RemoteControlConsentActivity"
    android:exported="false"
    android:excludeFromRecents="true"
    android:launchMode="singleTop"
    android:showWhenLocked="true"
    android:turnScreenOn="true"
    android:theme="@android:style/Theme.Material.Light.NoActionBar" />

<service
    android:name=".RemoteControlService"
    android:exported="false"
    android:foregroundServiceType="mediaProjection" />

<service
    android:name=".RemoteControlAccessibilityService"
    android:description="@string/remote_control_accessibility_description"
    android:exported="true"
    android:label="@string/remote_control_accessibility_label"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService" />
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/remote_control_accessibility_service" />
</service>
```

   שים לב: ב־Android 14+ הרשאת `USE_FULL_SCREEN_INTENT` מוגבלת כברירת מחדל
   לאפליקציות שיחה/שעון מעורר; אם לא תינתן, ה־consent יופיע כהתראת
   heads-up — עדיין נדרש אישור מפורש, רק פחות בולט.
3. **TURN**: כרגע STUN ציבורי בלבד. מאחורי NAT סימטרי ההקמה תיכשל
   ותסתיים נקי (`setup_timeout`/`ice_failed`). שרת TURN אפשר להוסיף
   ל־`RemoteControlPeer.iceServers()` בלי שינוי פרוטוקול; לא לשים
   credentials בקוד.
4. **גודל APK**: `io.github.webrtc-sdk:android` הוא AAR של כ־47MB.
   אם הגודל בעייתי, לבדוק את וריאנט ה־stripped (משנה package ל־
   `livekit.org.webrtc`, דורש החלפת imports).
5. בדיקת שני מכשירים אמיתיים: consent, דחייה, timeout, ניתוק מכל צד,
   תום 10 דקות, מגע עם/בלי נגישות, ושהשיקוף ממשיך תוך כדי סשן.
