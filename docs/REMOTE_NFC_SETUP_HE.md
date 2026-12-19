# הקמת שליטה מרחוק + NFC — מה בקוד ומה נשאר לפריסה

הקוד מלא. הדברים הבאים הם פעולות שרת/חשבון שדורשות אישור בעלים —
לא בוצעו כאן: החלת מיגרציות, פריסת Edge Functions, קביעת סודות,
יצירת webhooks, אימות דומיין מייל.

## כבר בקוד

- **FCM push**: פלאגין `com.google.gms.google-services` 4.4.2 ב־
  `app/build.gradle.kts`, `app/google-services.json` קיים, שירות
  `ManulFirebaseMessagingService` ב־Manifest, רישום טוקן
  (`register_push_token`, מיגרציה 014), פונקציית `notify-remote-sync`.
- **מייל מנהל**: פונקציית `notify-manager-request` — JWT של המבקש,
  גוף `{requestId}` בלבד, תביעה אטומית PENDING/FAILED→SENDING→SENT/FAILED,
  שליחה ב־Resend עם Idempotency-Key לפי מזהה הבקשה. האפליקציה כבר
  קוראת לה ומציעה ניסיון חוזר על אותה בקשה בלי כפילות.
- **NFC**: מיגרציה 016, פונקציות `nfc-sun-verify` ו־`nfc-tag-admin`,
  קריפטו AN12196 מאומת בווקטורים. הלקוח שולח JWT + apikey.

## סדר פריסה (באישור)

1. מיגרציות לפי הסדר: 013, 014, 015, 016 (014/016 נדרשות ל־push/NFC).
2. סודות Edge Functions (Supabase → Edge Functions → Secrets):
   - `FCM_SERVICE_ACCOUNT_JSON` — JSON חשבון שירות Firebase (רק שרת).
   - `REMOTE_PUSH_WEBHOOK_SECRET` — מחרוזת אקראית ארוכה.
   - `RESEND_API_KEY`, `MANAGER_NOTIFICATION_EMAIL`, `EMAIL_FROM`
     (שולח בדומיין מאומת ב־Resend: SPF + DKIM + DMARC).
   - `NFC_META_READ_KEY_HEX`, `NFC_MASTER_KEY_HEX` (32 בייט hex כל אחד).
3. פריסת פונקציות: `notify-remote-sync`, `notify-manager-request`,
   `nfc-sun-verify`, `nfc-tag-admin` (כולן עם verify-jwt דלוק).
4. Database Webhooks → `notify-remote-sync`, כותרת
   `x-manul-webhook-secret: <REMOTE_PUSH_WEBHOOK_SECRET>`:
   `remote_commands` INSERT, `chat_messages` INSERT,
   `unlock_requests` UPDATE, `pairing_requests` INSERT.
5. בנייה עם `MANUL_NFC_SUN_VERIFY_URL=https://<project>.supabase.co/functions/v1/nfc-sun-verify`.
6. ציוד תג NTAG 424 DNA (SDM, MAC offset = input offset, בלי enc),
   רישום דרך `nfc-tag-admin` כ־Root Admin.

## אימות אחרי פריסה

- שני מכשירים: שינוי מהמנהל כשהנשלט כבוי־מסך/Doze מגיע ב־push ומוחל;
  צ'אט שני כיוונים; מכשיר כבוי וחיבור אחרי שעות (תור 48 שעות).
- בקשת מנהל חדשה → מייל מגיע; ניסיון חוזר לא שולח כפול; אישור רק באפליקציה.
- הצמדת תג NFC פותחת שער; אותה הצמדה שוב נדחית (מונה שרוף).
