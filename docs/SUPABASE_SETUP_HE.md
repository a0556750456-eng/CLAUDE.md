# חיבור Supabase לפרויקט Manul

## פרטי הפרויקט
Project URL שהוגדר:
`https://mmfqznmdortogcbayrdd.supabase.co`

## מה כבר הוכן בקוד
- Gradle קורא את כתובת Supabase ואת המפתח הציבורי מתוך Gradle properties או משתני סביבה.
- כתובת הפרויקט כבר מוגדרת כברירת מחדל.
- המפתח הציבורי נקרא בשם `MANUL_SUPABASE_PUBLISHABLE_KEY`.
- אין צורך בקובץ Firebase או בחשבון Google בשביל חיבור Supabase.

## פעולות שיידרשו מהמשתמש לאחר השלמת קוד החיבור
1. ב-Supabase Dashboard לפתוח Project Settings → API Keys (או Connect) ולהעתיק את `Publishable key` שמתחיל ב-`sb_publishable_`.
2. למסור את ה-Publishable key בלבד לצורך הכנסת ערך התצורה, או להוסיף אותו מקומית כ-Gradle property בשם `MANUL_SUPABASE_PUBLISHABLE_KEY`.
3. ב-Supabase Authentication להפעיל את ספק ההתחברות שנבחר (מומלץ Email + Password) וליצור משתמש מנהל ומשתמש מכשיר מנוהל.
4. לוודא שה-SQL migration שבתיקיית `supabase/migrations` רץ בהצלחה ושה-Realtime מופעל לטבלאות הרלוונטיות.

## אבטחה
- Publishable key מיועד לשימוש לקוח, אבל RLS עדיין חייב להגן על כל שורה.
- לעולם אין להכניס לאפליקציה או ל-GitHub מפתח `secret` או `service_role`.
- אין להפעיל RLS permissive או לאפשר גישה ציבורית לטבלאות הניהול.
- צימוד מנהל דורש אישור מקומי מפורש במכשיר המנוהל.

## הערה
המסמך מתאר את פעולות ההגדרה. הוא אינו טוען שהמימוש המרוחק כבר מחובר או נבדק.
