# התראות מייל לבקשות מנהל — מנעול

## מה הוכן
- טבלת `public.manager_access_requests` לבקשות הרשאת מנהל.
- RLS: משתמש מחובר יכול להגיש בקשה עבור מכשיר שאינו בבעלותו ולקרוא רק את בקשותיו. אין הרשאת UPDATE/DELETE ישירה למשתמש רגיל.
- Edge Function בשם `notify-manager-request`, עם אימות JWT חובה. היא מקבלת רק `requestId`, טוענת את הבקשה בעצמה, מוודאת שהמבקש המחובר הוא בעל הבקשה ושהיא עדיין ממתינה, ואז שולחת הודעה לכתובת Root Admin.
- סטטוסי התראה: PENDING → SENDING → SENT; כישלון מסומן FAILED וניתן לנסות שוב.
- ההודעה מציינת שהבקשה ממתינה לאישור ואינה מעניקה הרשאה בעצמה.

## הגדרת ספק המייל
נבחר Resend לשליחת מיילים מצד שרת. אין להכניס מפתח API לאפליקציית Android, לקוד GitHub או ל-SQL.

ב-Supabase Dashboard → Project → Edge Functions → Secrets יש להגדיר:
- `RESEND_API_KEY`: מפתח API שנוצר בחשבון Resend.
- `MANAGER_NOTIFICATION_EMAIL`: כתובת Root Admin שנמצאה בפרופיל Supabase.
- `EMAIL_FROM`: כתובת שולח מדומיין שאומת ב-Resend, לדוגמה בפורמט `Manul <notifications@your-verified-domain>` (יש להחליף לדומיין שבבעלותך).

המשתנים המובנים של Supabase Edge Functions (`SUPABASE_URL`, `SUPABASE_ANON_KEY`, `SUPABASE_SERVICE_ROLE_KEY`) משמשים את הפונקציה; אין להעתיק אותם לקוד.

## הפעלה מצד האפליקציה
לאחר יצירת בקשה מאומתת ב-`manager_access_requests`, האפליקציה צריכה לקרוא ל:
`POST /functions/v1/notify-manager-request`
עם JWT של המשתמש המחובר ועם גוף JSON המכיל `requestId` בלבד. אין לשלוח כתובת נמען או פרטי בקשה מהלקוח; הפונקציה קוראת אותם מהשרת.

## מה עדיין לא הושלם
- מפתח Resend ודומיין שולח מאומת אינם זמינים כרגע, ולכן שליחת מייל אמיתית עדיין לא הופעלה.
- עדיין נדרש לחבר את מסך בקשת המנהל באפליקציית Android ליצירת הרשומה ולקריאה לפונקציה. הטבלה והפונקציה מוכנות כתשתית; אין לטעון שמסך הבקשות או אישור Root Admin כבר הושלמו.
- יש להשלים בנפרד מסך Root Admin מאובטח לאישור/דחייה, עם בדיקת תפקיד בצד שרת בלבד.
