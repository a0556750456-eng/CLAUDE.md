# התאמת היסטוריית המיגרציות של Supabase

## מצב שנבדק ב־21.12.2026

היסטוריית supabase_migrations.schema_migrations בפרויקט הפעיל מכילה 11 גרסאות:

- 20260613211523 — init_chat_schema
- 20261216210342 — manul_remote_management
- 20261216210349 — remote_command_batches
- 20261217004602 — manul_pairing_access_hardening
- 20261217131835 — installed_app_snapshot_sync
- 20261217132034 — private_trigger_and_membership_functions
- 20261217133312 — chat_retention_and_pinning
- 20261217133402 — chat_retention_cron
- 20261217213417 — enforce_full_48h_chat_message_deletion
- 20261217213718 — create_manager_access_requests
- 20261217213849 — harden_manager_access_request_insert

במקביל, בבדיקת הסכמה החיה נמצאו approved_admins.expires_at, טבלת nfc_tags, העמודה devices.root_admin_access_allowed וטבלת error_reports, אף שהמיגרציות המקומיות 015–018 אינן מופיעות בהיסטוריית ההרצות.

בתיקיית supabase/migrations המקומית יש גם שמות גרסה כפולים: 007, 008, 009 ו־010. לכן אין התאמה בטוחה של "מספר קובץ = גרסה שהוחלה".

## מה אסור לעשות כרגע

- לא להריץ supabase db push או supabase migration up מול הפרויקט.
- לא לסמן את 015–018 כ־applied באופן ידני רק על סמך קיום חלק מהטבלאות.
- לא למחוק או למזג קובצי מיגרציה כפולים לפני השוואת SQL מלאה.
- לא לשחזר את הפרויקט או לאפס את schema_migrations.

פעולות כאלה עלולות לגרום להרצה כפולה, לשינוי הרשאות או לאובדן נתונים.

## דרך התיקון הבטוחה

1. לשמור snapshot/גיבוי של הסכמה והנתונים לפני כל שינוי.
2. להפיק מהפרויקט הפעיל dump של הסכמה בלבד, כולל פונקציות, טריגרים, מדיניות RLS, grants, indexes ו־extensions.
3. להשוות כל קובץ SQL מקומי מול הסכמה החיה, לא רק לפי שמות טבלאות.
4. ליצור baseline חדש וממוספר לפי timestamp, ולתעד אילו שינויים כבר קיימים בפועל.
5. רק לאחר שה־baseline עבר בדיקה, לבצע migration repair לרשימת הגרסאות המדויקת ולהריץ dry-run בסביבת staging.
6. להחיל שינויים חדשים כ־migration חדש בלבד; לא לשכתב migrations שכבר הופעלו.

## SQL חדש להגבלת דיווחי תקלות

הקובץ supabase/reconciliation/20261221_error_report_rate_limits.sql מוסיף טבלת הגבלת קצב ופונקציה אטומית שמשמשת את Edge Function report-error.

הוא נמצא בתיקיית reconciliation בכוונה ואינו migration פעיל. יש להעבירו לסדרת migrations מסודרת רק אחרי השלמת ה־baseline והאישור המפורש להחלה בפרויקט.

## מה נדרש לפני פריסה

- לוודא שקיימת טבלת error_reports ושמבנה העמודות שלה תואם לקוד.
- להחיל את SQL של rate limiting בסביבת staging ולבדוק הגבלת IP וטביעת תקלה במקביליות.
- להגדיר ב־Edge Function secrets את REPORT_ERROR_PUBLISHABLE_KEY ואת ERROR_REPORT_RATE_LIMIT_SALT.
- לפרוס את report-error רק אחרי בדיקת staging.
- לפרוס את nfc-sun-verify ואת notify-remote-sync רק אחרי בדיקת הרשאות מנהל שפג תוקפו ומנהל בתוקף.

המסמך וה־SQL אינם משנים את הפרויקט החי.


## אימות נוסף מול הפרויקט החי — 21.12.2026

- פרויקט Supabase שנבדק הוא `avavav` (ref: `gzhtftejgothblhahkqo`), ולא פרויקט Connect.
- הפונקציות `nfc-sun-verify` (גרסה 4), `notify-remote-sync` (גרסה 4) ו־`report-error` (גרסה 3) כבר מסומנות ACTIVE בפרויקט. לכן ההערה הישנה בקוד `report-error` שלפיה היא אינה פרוסה אינה משקפת את מצב הפרויקט הנוכחי.
- `report-error` החיה עדיין משתמשת בבדיקת קידומת `sb_publishable_` ואינה מפעילה הגבלת קצב לפי IP; התיקון בענף זה מחליף את הבדיקה לאימות מפתח מדויק ומוסיף RPC להגבלת קצב. התיקון עדיין לא נפרס.
- מבנה `public.error_reports` החי תואם לעמודות שבמיגרציה המקומית 018, אך גרסה 018 אינה מופיעה ביומן המיגרציות. אין להסיק מכך שמותר לסמן אותה כ־applied בלי השוואה מלאה.
- הפונקציה `consume_error_report_rate_limit` עדיין אינה קיימת בפרויקט החי. ה־SQL החדש הוא תנאי מקדים לפריסת הגרסה המוקשחת של `report-error`.
- כל הבדיקות האלו היו קריאות בלבד. לא הוחלו SQL, לא הוגדרו secrets ולא נפרסו פונקציות.

בדיקת טיפוסים אוטומטית לשלוש פונקציות ה־Edge שנגעו בהן נוספה ל־GitHub Actions בענף העבודה, כדי שה־CI יבדוק גם Deno ולא רק את בניית Android.
