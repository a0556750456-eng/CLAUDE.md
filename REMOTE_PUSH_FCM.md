# שליטה מרחוק בלי סריקה — התעוררות ב־push (FCM)

המכשיר לא סורק את Supabase כל הזמן. הוא מסנכרן פעם אחת כשהשירות עולה
(פתיחת אפליקציה/צימוד), ואז יושב ריק — בלי טיימר, בלי wakelock, בלי רשת —
עד ש־Supabase שולח הודעת FCM שקטה: "יש דברים חדשים". אז המכשיר מתעורר,
מושך את השינויים ומחיל אותם אוטומטית, בלי אישור במכשיר (אחרי הצימוד
הראשוני). תור 48 השעות נשאר: שינוי שנשלח כשהמכשיר כבוי מחכה ומוחל בהתעוררות.

## מה כבר בקוד

- `SupabaseRemoteManagementService`: הוסרה לולאת ה־15 שניות. סנכרון אחד
  בהתחלה, אחר כך המתנה לטריגר (`RemotePushWakeup.triggers`, conflated —
  פרץ התראות = סנכרון אחד נוסף).
- `ManulFirebaseMessagingService`: מקבל `data: {type: remote_sync}`,
  מעיר את שירות הניהול; `onNewToken` שומר טוקן ורושם אותו בסנכרון הבא.
- `SupabaseRemoteManagementService`: בכל סנכרון מונע-אירוע קורא גם את
  `FirebaseMessaging.getInstance().token` (בדרך כלל מהמטמון), ושומר/רושם
  מחדש אם הטוקן השתנה. כך התקנה קיימת אינה תלויה רק במועד שבו `onNewToken`
  נקרא ביחס להתחברות לחשבון. אין timer או polling חדש.
- `SupabaseRemoteRepository.registerPushToken` → RPC `register_push_token`.
- מיגרציה `supabase/migrations/014_remote_push_tokens.sql`: טבלת
  `push_tokens` + RLS (רק הטוקנים של עצמך) + RPC רישום. **לא הוחלה** —
  דורשת אישור בעלים כמו 007–013.
- Edge Function `supabase/functions/notify-remote-sync/index.ts`: מקבלת
  webhook, מוצאת נמענים (בעל המכשיר / מנהלים מאושרים), שולחת FCM
  data-only בעדיפות גבוהה, מוחקת טוקנים מתים. בלי תוכן בהתראה עצמה.
- תלות `firebase-messaging` נוספה ל־`app/build.gradle.kts`.

## מצב פריסה שנבדק ב־24 בדצמבר 2026

- פרויקט Supabase פעיל; הפונקציה `notify-remote-sync` פרוסה ופעילה.
- קיימת טבלת `push_tokens` עם RLS שמאפשר למשתמש לנהל רק את הטוקנים שלו,
  ו־RPC `register_push_token`.
- קיימים ארבעה Database Triggers עבור `remote_commands`,
  `chat_messages`, `unlock_requests` ו־`pairing_requests`.
- בקשות webhook אחרונות חזרו HTTP 200; חלקן החזירו `sent: 1`
  (FCM קיבל הודעה לטוקן רשום), וחלקן `sent: 0 / no tokens`.
- בזמן הבדיקה היה טוקן רשום למכשיר Android 10, אך לא נמצא טוקן רשום
  למכשיר Android 15. תיקון בקוד דואג למשוך את הטוקן הנוכחי מה־SDK
  בסנכרון הבא ולרשום אותו אם חסר/התחלף.
- טבלת הטוקנים וה־triggers כבר קיימים במסד, אף שמיגרציה 014 אינה מופיעה
  בהיסטוריית המיגרציות. אין להחיל מחדש את קובץ 014 הישן בלי להתאים אותו
  למימוש המאובטח שכבר נמצא במסד.

## מה עוד נדרש לאימות מלא

1. לבנות ולהתקין גרסה חדשה על שני המכשירים, לפתוח את הניהול פעם אחת,
   ולאמת שלכל מכשיר נרשם FCM token.
2. לבדוק פקודה מהמנהל כשהמסך כבוי וב־Doze, ולאמת זמן שליחה, קבלה,
   ביצוע ו־ACK בנפרד.
3. לבדוק צ'אט לשני הכיוונים, אישור צימוד ובקשת פתיחה.
4. לבדוק מכשיר ללא Google Play Services ולוודא שמנגנון הגיבוי מתנהג
   בצורה ברורה ולא מבטיח התראה מיידית.
5. לטפל בנפרד בשגיאות DNS/רשת במכשיר: Push אינו פותר מצב שבו המכשיר
   אינו מצליח לפתור כתובות או להגיע ל־Supabase אחרי שהתעורר.


1. ~~פרויקט Firebase~~ — נוצר (Manul, חינמי) והאפליקציה `com.manul.lock` רשומה.
2. ~~**`google-services.json` + פלאגין**~~ — `app/google-services.json`
   קיים ופלאגין `com.google.gms.google-services` 4.4.2 הופעל ב־
   `app/build.gradle.kts` (גרסה מקובעת שם, בלי שינוי קובץ root).
3. ~~הצהרת Manifest~~ — נוספה ל־`app/src/main/AndroidManifest.xml` ב־overlay:
   ```xml
   <service android:name=".ManulFirebaseMessagingService" android:exported="false">
       <intent-filter>
           <action android:name="com.google.firebase.MESSAGING_EVENT" />
       </intent-filter>
   </service>
   ```
4. **אישור והחלת מיגרציה 014** ב־Supabase.
5. **פריסת Edge Function** `notify-remote-sync` + סודות:
   `FCM_SERVICE_ACCOUNT_JSON` (חשבון שירות Firebase, רק בשרת — לעולם לא
   באפליקציה/ריפו) ו־`REMOTE_PUSH_WEBHOOK_SECRET`.
6. **Database Webhooks** ב־Supabase → אותה פונקציה, עם כותרת
   `x-manul-webhook-secret`: `remote_commands` INSERT,
   `chat_messages` INSERT, `unlock_requests` UPDATE,
   `pairing_requests` INSERT.

## מגבלות בכנות

- עד שכל החסר למעלה מוגדר: אין polling יותר, אז שינוי מרחוק מוחל רק
  בסנכרון הבא — פתיחת אפליקציה/שירות או רענון ידני. תור 48 השעות שומר
  על השינוי. לכן לא לפרסם את הסרת ה־polling לפני ש־FCM עובד במכשיר אמיתי,
  או להחזיר זמנית סנכרון ביטחון נדיר (למשל WorkManager כל 6 שעות).
- FCM בעדיפות גבוהה מעיר גם Doze, אבל יצרנים אגרסיביים עלולים לעכב;
  המכשיר עדיין צריך הרשאת "ללא הגבלת סוללה"/autostart בהקמה.
- בדיקת שני מכשירים חובה: שינוי מהמנהל כשהמכשיר הנשלט כבוי־מסך/Doze,
  הודעת צ'אט לשני הכיוונים, מכשיר כבוי לגמרי וחיבור אחרי שעות.
