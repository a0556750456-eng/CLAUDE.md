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
- `SupabaseRemoteRepository.registerPushToken` → RPC `register_push_token`.
- מיגרציה `supabase/migrations/014_remote_push_tokens.sql`: טבלת
  `push_tokens` + RLS (רק הטוקנים של עצמך) + RPC רישום. **לא הוחלה** —
  דורשת אישור בעלים כמו 007–013.
- Edge Function `supabase/functions/notify-remote-sync/index.ts`: מקבלת
  webhook, מוצאת נמענים (בעל המכשיר / מנהלים מאושרים), שולחת FCM
  data-only בעדיפות גבוהה, מוחקת טוקנים מתים. בלי תוכן בהתראה עצמה.
- תלות `firebase-messaging` נוספה ל־`app/build.gradle.kts`.

## מה חסר ל־FCM (בלי זה אין התעוררות)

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
