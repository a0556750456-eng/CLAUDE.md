# Supabase — פקיעת הרשאת מנהל, הקשחת אבטחה וביצועים (מיגרציה 015)

**מצב: לא הוחל.** המסמך והמיגרציה `supabase/migrations/015_manager_expiry_security_perf.sql`
הוכנו בלבד. החלה היא שינוי Supabase ודורשת אישור מפורש של הבעלים לפני ביצוע.
**עדכון 24.12.2026:** מיגרציה `20261224104351_disable_remote_screen_control.sql` כבר הוחלה:
שיקוף המסך/נגיעות מרחוק הושבתו, הרשאות authenticated לטבלאות האיתות ולפונקציות העזר נשללו,
והטבלאות נשמרו ללא מחיקת נתונים. אין להחזיר את מדיניות remote-control במיגרציה 015.

## מה המיגרציה עושה

### 1. פקיעת הרשאת מנהל — שנה

- עמודת `expires_at` חדשה ב־`manager_access_requests` וב־`approved_admins`
  (ועמודת `expired_at` ב־`manager_access_requests` לסימון שטופלה פקיעה).
- `decide_manager_access_request()` — אישור קובע `expires_at = now() + שנה`;
  דחייה משאירה `null`. אישור מחודש של מנהל שכבר מצומד מאריך גם את שורת
  `approved_admins` הקיימת לאותו תאריך.
- `has_approved_manager_access()` ו־`is_approved_admin()` בודקים
  `expires_at > now()` — **fail-closed**: `null` נחשב פג תוקף. מעקף ה־Root Admin
  ב־`has_approved_manager_access()` נשאר כפי שהיה ב־012, בלי פקיעה.
- טריגר על `approved_admins`: כל שורה חדשה מקבלת לכל היותר שנה, ומתיישרת
  לתאריך הפקיעה של אישור המנהל אם הוא מוקדם יותר — כך שהצימוד לא חורג
  מהאישור שמאחוריו. בנוסף נקבע `default` של שנה לעמודה, כדי שזרימת
  הצימוד הקיימת (שלא מגדירה `expires_at`) לא תיצור הרשאה נצחית.
- טריגר + מדיניות insert על `manager_access_requests`: המבקש לא יכול לקבוע
  לעצמו `expires_at`/`expired_at` מראש.
- **תקופת חסד בהחלה:** הרשאות קיימות (`APPROVED` / שורות `approved_admins`)
  מקבלות שנה מרגע ההחלה, לא רטרואקטיבית מתאריך האישור המקורי. זו החלטת
  בעלים — אפשר לקצר לפני ההחלה אם רוצים שהרשאות ישנות יפקעו מיד.

### 2. ביטול ופקיעה מבטלים פקודות ממתינות + audit

- `revoke_approved_admin()` מאחד את שתי הגרסאות ההיסטוריות: מ־007 ביטול
  פקודות `PENDING`/`PROCESSING`, מ־012 הרשאת בעלים־או־המנהל־עצמו, ביטול
  בקשת המנהל המאושרת ורשומת audit. **שימו לב: 012 דרס את 007 ואיבד בשקט את
  ביטול הפקודות** — 015 מחזיר אותו.
- `claim_remote_command()` (מ־007) בודק עכשיו גם שהרשאת המנהל לא פגה;
  פקודה שנכנסה לתור לפני הפקיעה מבוטלת בזמן ה־claim ולא מתבצעת.
- `expire_manager_access(device_id)` חדש — sweep למכשיר אחד, ל־Root Admin
  או לבעל המכשיר: מבטל פקודות ממתינות של מנהלים שפג תוקפם וכותב רשומת
  audit אחת `EXPIRED` לכל בקשה שפגה (`expired_at` מונע כפילויות בהרצות
  חוזרות). מחזיר כמה פקודות בוטלו. הפקיעה עצמה נאכפת בזמן בדיקה, כך
  שה־sweep הוא ניקיון + audit, לא גבול האבטחה.
- מדיניות ה־remote-control ההיסטורית הוסרה. אין ליצור מחדש מדיניות insert/select/update
  ל־`remote_control_sessions` או `remote_control_signals`; הגישה נשארת חסומה ל־authenticated.
- מגבלה ידועה: שורת `approved_admins` ישנה בלי בקשת מנהל תקבל ביטול פקודות
  ב־sweep אבל לא רשומת audit (אין בקשה לצרף, ולא ממציאים actor).
- סטטוס הבקשה נשאר `APPROVED` גם אחרי פקיעה (לא נוסף סטטוס `EXPIRED`
  ל־`manager_access_requests`, כי לא ידוע איך הלקוח מטפל בערך חדש);
  הפקיעה נגזרת מ־`expires_at`. ערך `EXPIRED` נוסף רק ל־`decision` ב־audit,
  שהוא צד־שרת בלבד.

### 3. הקשחת SECURITY DEFINER

לכל הפונקציות שהוגדרו במיגרציות 007–014: `search_path = ''`,
`revoke ... from public, anon`, `grant execute ... to authenticated` בלבד.
פונקציות טריגר בלבד לא מקבלות grant בכלל.

| מיגרציה | פונקציות |
|---|---|
| 007–008 | `create_remote_command_batch` אוחד לפונקציה אחת עם `_expected_state_version` אופציונלי בסוף; ללא overloads (מיגרציה 20261224103520). |
| 009 | `prune_chat_messages`, `prune_expired_chat_messages_on_insert` (טריגר, בלי grant) |
| 012 | `is_root_admin`, `has_approved_manager_access`, `decide_manager_access_request`, `revoke_approved_admin` |
| 013 | `is_remote_control_participant`, `cleanup_remote_control` (ה־search_path הוקשח; authenticated אינו מורשה להפעיל אותן, cleanup נשאר ל־service_role בלבד) |
| 014 | `register_push_token` (היה `search_path = public` — תוקן ל־`''`) |
| חדש ב־015 | `expire_manager_access`, `enforce_manager_request_insert`, `enforce_approved_admin_expiry` (טריגרים בלי grant) |

גופי הפונקציות נקראו ב־007–014 וכולם מוסמכים במלואם (`public.*` / `auth.*`),
לכן `search_path = ''` בטוח עבורן.

### 4. טבלאות סגורות

`root_admins` ו־`manager_access_audit`: RLS דלוק, **אין מדיניות, אין grants**
ל־`anon`/`authenticated`/`public`. רק פונקציות SECURITY DEFINER ו־`service_role`
נוגעים בהן. המיגרציה מוחקת כל מדיניות שקיימת עליהן (אם נוספה מחוץ ל־007–014)
כדי לאכוף את הסגירה — לבדוק ב־`pg_policies` לפני ההחלה שזה לא מפתיע.
זכרו: `service_role` עוקף RLS — המפתח שלו לעולם לא נכנס לאפליקציה או לריפו.

### 5. ביצועי RLS ואינדקסים

- כל המדיניות מ־010–014 נוצרו מחדש עם `(select auth.uid())` במקום
  `auth.uid()` — Postgres מחשב פעם אחת לשאילתה (initplan) במקום לכל שורה.
- שתי מדיניות ה־SELECT על `manager_access_requests` (של המבקש מ־010 ושל
  ה־Root Admin מ־012) אוחדו לאחת — שתי מדיניות permissive לאותה פעולה הן
  אזהרת ביצועים מוכרת של ה־advisor.
- אינדקסים לעמודות FK/סינון ידועות מ־007–014 בלבד: בקשות מנהל
  (מבקש/מכשיר/סטטוס/פקיעה/`reviewed_by`), audit (בקשה/מכשיר/מבקש/actor),
  `approved_admins`, `remote_commands` (claim/expire/revoke/batch),
  `chat_messages` (ניקוי 48 שעות), `devices(owner_uid)`,
  `pairing_requests`, `remote_control_sessions`.
  אינדקסים שכבר קיימים ב־010/013/014 לא שוכפלו.
- האינדקסים נוצרים בלי `CONCURRENTLY` (אי אפשר בתוך טרנזקציית מיגרציה).
  בקנה המידה הנוכחי זה בסדר; אם טבלה כלשהי גדלה מאוד — ליצור אותם
  `CONCURRENTLY` מחוץ למיגרציה.

## הנחות — חובה לאמת לפני החלה

הסכמה המלאה לא נמצאת בריפו: מיגרציות 001–006 לא נמצאו בעותקים שנבדקו
(`pr56-fix`, `root-admin-fix`, `release-132`). 015 מסתמך רק על מה שמופיע
ב־007–014, ומסמן את השאר:

1. **`is_approved_admin(text)`** מוזכר ב־007/008/009 אבל מוגדר לפני 007.
   015 מגדיר אותו מחדש בהנחה שהוא "קיימת שורת `approved_admins` ל־
   (device_id, auth.uid())" **ובלי** סעיף בעל־מכשיר (כי 007/009 משתמשים בו
   לצד `is_device_owner()`). אם הגוף הנוכחי שונה — לעצור ולעדכן את 015.
2. **`is_device_owner(text)`** — הגוף לא ידוע, לכן 015 רק מהדק revoke/grant
   ולא משנה לו `search_path` בעיוורון (גוף לא מוסמך יישבר תחת `''`).
   אחרי אימות שהגוף מוסמך במלואו — להריץ בנפרד:
   `alter function public.is_device_owner(text) set search_path = '';`
3. **מפתח ראשי/עמודות של `approved_admins`** לא ידועים מעבר ל־`device_id`,
   `admin_uid`. האינדקס החדש הוא בסדר עמודות הפוך מהמפתח הסביר, אבל לבדוק
   כפילות ב־advisor.
4. **מדיניות/פונקציות מחוץ ל־007–014** שמסתמכות על `approved_admins` בלי
   בדיקת פקיעה (למשל מדיניות SELECT על `remote_commands`/`chat_messages`)
   לא נראות מכאן. לחפש אותן (שאילתה למטה) ולהוסיף בדיקת `expires_at` אם צריך.
5. **013/014 טרם הוחלו** לפי הכותרות שלהן. 015 מניח ש־007–014 הוחלו לפי
   הסדר; אם מדלגים על 013/014, 015 ייכשל על האובייקטים שלהם — לא להחיל חלקית.
6. הלקוח (Kotlin) לא עודכן במשימה זו: ייתכן שאין תצוגת תאריך פקיעה,
   ומנהל שפג תוקפו יראה שגיאות הרשאה גנריות עד שיוגש בקשה חדשה.

### שאילתות אימות (לקריאה בלבד, לפני החלה)

```sql
-- גופי הפונקציות שלא נמצאים בריפו
select pg_get_functiondef('public.is_approved_admin(text)'::regprocedure);
select pg_get_functiondef('public.is_device_owner(text)'::regprocedure);

-- כל מדיניות שמזכירה approved_admins (חשד לבדיקת פקיעה חסרה)
select tablename, policyname, qual, with_check
from pg_policies
where schemaname = 'public'
  and (qual ilike '%approved_admins%' or with_check ilike '%approved_admins%');

-- מדיניות קיימת על הטבלאות הסגורות (015 ימחק אותה)
select tablename, policyname from pg_policies
where schemaname = 'public'
  and tablename in ('root_admins', 'manager_access_audit');

-- כמה הרשאות קיימות יקבלו תקופת חסד
select count(*) from public.manager_access_requests where status = 'APPROVED';
select count(*) from public.approved_admins;

-- אינדקסים קיימים על הטבלאות ש־015 מוסיף להן אינדקסים (כפילויות)
select tablename, indexname, indexdef from pg_indexes
where schemaname = 'public'
  and tablename in ('approved_admins','remote_commands','chat_messages',
                    'devices','pairing_requests','manager_access_requests',
                    'manager_access_audit','remote_control_sessions');
```

### בדיקות advisor נדרשות (לפני ואחרי)

בדשבורד: **Advisors → Security / Performance**, וגם `get_advisors` אם עובדים
דרך כלי ניהול. לצלם מצב לפני, להחיל, ולוודא ש:

- Security: אין `function_search_path_mutable` לפונקציות שברשימה למעלה
  (חוץ מ־`is_device_owner` עד לאימות הגוף); אין פונקציית SECURITY DEFINER
  נגישה ל־`anon`; אזהרת `rls_enabled_no_policy` על `root_admins` /
  `manager_access_audit` היא **צפויה ורצויה** (טבלאות סגורות בכוונה).
- Performance: אין `auth_rls_initplan` על המדיניות שנוצרו מחדש; אין
  `multiple_permissive_policies` על `manager_access_requests` SELECT;
  `unindexed_foreign_keys` הצטמצם; לבדוק `duplicate_index` / `unused_index`
  אחרי תקופת שימוש — אינדקס שלא בשימוש למחוק במיגרציה הבאה, לא מיד.
- כל אזהרה חדשה שלא הופיעה לפני ההחלה — לעצור ולבדוק, לא להתעלם.

## הגנת סיסמאות דלפו (Leaked Password Protection) — דשבורד, לא קוד

זו הגדרת Supabase Auth, לא משהו שמיגרציית SQL יכולה להפעיל. לאמת ולהפעיל
בדשבורד של פרויקט `Av`:

1. **Authentication → Providers → Email** (בגרסאות דשבורד אחרות תחת
   Authentication → Settings / Password security) — להפעיל
   **"Prevent use of leaked passwords"** (בדיקה מול HaveIBeenPwned).
   המיקום המדויק בתפריט משתנה בין גרסאות דשבורד — לחפש "leaked".
2. שימו לב: הפיצ'ר עשוי לדרוש תוכנית בתשלום (Pro). אם המתג נעול/חסר —
   זו מגבלת תוכנית, לא תקלה; לתעד ולהחליט אם משדרגים.
3. אפשר לאמת גם דרך Management API: שדה `password_hibp_enabled` בהגדרות
   ה־Auth של הפרויקט צריך להיות `true`.
4. **בדיקה אמיתית:** ליצור משתמש בדיקה עם סיסמה דלופה מוכרת
   (למשל `Password123!`) — ההרשמה/שינוי הסיסמה צריכים להידחות.
   לא להשתמש בסיסמה אמיתית של אף אחד, ולמחוק את משתמש הבדיקה אחר כך.
5. ההגנה חלה על הרשמה ושינוי סיסמה חדשים; סיסמאות קיימות לא נבדקות
   רטרואקטיבית.

## מייל למנהל (Resend) — מה חסר ומה לבדוק

ב־`release-132` לא נמצא קוד שליחת מייל למנהל (יש רק Edge Function
`notify-remote-sync` ל־push). ב־`manager_access_requests` יש תשתית סטטוס
(`notification_status`: `PENDING/SENDING/SENT/FAILED`, `notification_sent_at`,
`notification_error`), אבל השולח עצמו לא נמצא בריפו הזה. כדי שזה יעבוד באמת:

1. **דומיין ב־Resend:** לאמת דומיין שליחה (רשומות SPF + DKIM, ורצוי DMARC)
   ולשלוח מכתובת על הדומיין המאומת — לא מדומיין ברירת המחדל של Resend
   לשימוש אמיתי.
2. **סודות:** מפתח Resend וכתובת המייל של ה־Root Admin נשמרים כסודות של
   Edge Function (`supabase secrets set RESEND_API_KEY=...` וכדומה) —
   לעולם לא באפליקציה, לא בריפו, לא במיגרציה.
3. **מסלול הפעלה:** להגדיר מי מפעיל את השליחה על בקשה חדשה (Database
   Webhook על insert ל־`manager_access_requests` → Edge Function, או
   קריאה מהלקוח אחרי יצירת הבקשה), עם מעברי סטטוס אטומיים
   (`PENDING → SENDING → SENT/FAILED`) כדי שלא יישלח פעמיים.
4. **בדיקה אמיתית מקצה לקצה:** חשבון מנהל בדיקה מגיש בקשה למכשיר בדיקה →
   המייל מגיע לתיבת ה־Root Admin (כולל בדיקת ספאם) → הסטטוס בשורה הופך
   ל־`SENT` עם `notification_sent_at`; ואז בדיקת כשל מבוקרת (מפתח שגוי
   בסביבת בדיקה) → `FAILED` + `notification_error`, בלי לאבד את הבקשה.
5. תוכן המייל: שם המבקש, המכשיר, וקישור/הנחיה לאישור — בלי פרטים רגישים
   ובלי קישור שמאשר בלחיצה אחת בלי התחברות.

## סדר החלה ואישור בעלים

1. **אישור בעלים מפורש** להחלת 015 (ול־013/014 אם טרם הוחלו) — בלי אישור
   לא מחילים, גם אם הכול מוכן.
2. להריץ את שאילתות האימות למעלה + לצלם advisor (Security + Performance).
   במיוחד לאמת את גוף `is_approved_admin`.
3. תקופת החסד היא שנה כברירת מחדל במיגרציה. `cleanup_remote_control()`
   כבר הוגבל ל־`service_role` בלבד במיגרציה 20261224104351.
4. גיבוי/נקודת שחזור של הפרויקט לפני ההחלה, לפי יכולות התוכנית.
5. להחיל לפי הסדר: 013, 014 (אם טרם הוחלו), ואז 015 — בטרנזקציה אחת.
6. advisor אחרי ההחלה + השוואה ל"לפני".
7. **בדיקות פונקציונליות** עם חשבונות בדיקה:
   - אישור בקשה קובע `expires_at` ≈ עוד שנה; דחייה משאירה `null`.
   - מנהל עם `expires_at` בעבר (לעדכן ידנית שורת בדיקה): צימוד חדש נדחה,
     `create_remote_command_batch` נדחה, פקודה ממתינה מבוטלת ב־claim,
     קריאה/כתיבה ל־`remote_control_sessions` ול־`remote_control_signals` נדחית ל־authenticated; הוספת `remote_control_request` ל־`remote_commands` נדחית על ידי CHECK constraint.
   - ביטול (`revoke_approved_admin`) מבטל פקודות ממתינות וכותב audit `REVOKED`.
   - `expire_manager_access` כותב audit `EXPIRED` פעם אחת בלבד בהרצה כפולה.
   - קריאת RPC בלי התחברות (`anon`) נדחית; `root_admins` /
     `manager_access_audit` לא נגישים למשתמש מחובר רגיל.
   - ה־Root Admin עדיין מאשר/דוחה, ובעל מכשיר עדיין מצמד מנהל תקף.
8. להפעיל/לאמת Leaked Password Protection + בדיקת סיסמה דלופה (למעלה).
9. להשלים את מסלול מייל המנהל ב־Resend + בדיקה אמיתית (למעלה), אם טרם נעשה.

### Rollback (מתווה, לא סקריפט)

ההחלה הפיכה בעיקרון: להחזיר את גופי הפונקציות מ־007/012/013, למחוק את
הטריגרים והעמודות החדשות ואת האינדקסים שנוספו, ולהחזיר את המדיניות
המקוריות. שימו לב שמחיקת `expires_at` מוחקת גם את מידע הפקיעה שנצבר,
ושרשומות audit `EXPIRED` יישארו אם לא מוחקים אותן ידנית. לא הוכן סקריפט
rollback — אם צריך, לכתוב אותו לפני ההחלה ולא אחרי תקלה.
