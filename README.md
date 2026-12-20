# מנעול 1.3.2 — גרסה מאוחדת

versionCode 46, versionName 1.3.2. בלי דחיפה/מיזוג/הרצה/בנייה.

## 1.3.6 — מסך בית, immersive והדלקה מהירה (2026-12-20)
- בכל מצב קונסולה/קיוסק לכמה אפליקציות/קיוסק לאפליקציה אחת מנעול נקבעת באמת כמסך הבית: עם Device/Profile Owner בשקט דרך persistent preferred HOME עם אימות, ובלי בעלות דרך בקשת ROLE_HOME תקפה מהמסך הקדמי (startActivityForResult). סירוב לא משאיר מצב חצי־דלוק שקט: מצב ידני חוזר אחורה, ובמצב מתוזמן/מרחוק/מתחת נשאר באנר קבוע בלאונצ׳ר עם כפתור בחירה חוזר.
- במסך הלאונצ׳ר עצמו immersive מלא: פס הסטטוס ולחצני הניווט מוסתרים (החלקה מציגה אותם זמנית), בלי לשנות את הגדרת שורת הסטטוס הרגילה/פרופיל הלאונצ׳ר ובלי לחסום יציאה מכוונת דרך התפריט הצף ושער הסיסמה.
- אפליקציה מאושרת שנפתחה מהלאונצ׳ר מצטרפת למשימה שלו כשאפשר, כך ש־Back בשורש שלה חוזר למנעול; Home/מחוות חוזרים למנעול כי היא מסך הבית המאומת. יציאה מכוונת (סיסמה/הגדרות/כיבוי) עדיין חוזרת אוטומטית למסך הבית הרגיל.
- כיבוי לאונצ׳ר בכל דרך — ידני, יציאה עם סיסמה, כיבוי מרחוק, סוף חלון תזמון ושחזור מלא — מבטל את מנעול כברירת מחדל ומחזיר את מסך הבית הרגיל: עם בעלות בשקט, ובלי בעלות נפתח אוטומטית מסך בחירת מסך הבית המדויק של Android (עם התראת מסך־מלא אם פתיחה מרקע חסומה), ולא נשארת מנעול ברירת מחדל בשקט. תחילת חלון תזמון קובעת את מנעול כמסך בית ופותחת את הלאונצ׳ר; סוף חלון עם מצב ידני מתחת נשאר בלאונצ׳ר.
- הדלקה מהירה: ב־LOCKED_BOOT_COMPLETED רק יישור שקט של מדיניות מסך הבית מהמטמון המוגן־מכשיר, בלי נתונים מוצפנים ובלי פתיחת מסך לפני פתיחת נעילה ראשונה. ב־BOOT_COMPLETED/USER_UNLOCKED המסך הנכון נפתח מיד מהמטמון בלבד (לאונצ׳ר/קיוסק פעיל או חלון תזמון פעיל — מסך הלאונצ׳ר עם immersive; בלי מצב — האפליקציה הראשית בלי השתלטות על הבית הרגיל), ורק אחרי המסגרת הראשונה נטענים העדפות מוצפנות, לוחות זמנים ובדיקות. חלון שהתחיל/הסתיים כשהמכשיר היה כבוי מתוקן ברענון התזמון שאחרי הפתיחה. רקע הלאונצ׳ר מפוענח ברקע עם גרדיאנט מיידי. בלי הרשאת שכבת־על/פטור אחר, Android 10+ עלולה לחסום פתיחה מרקע — אז התראת מסך־מלא היא נקודת הכניסה, והיא תלויה בהרשאות התראות/מסך־מלא של המכשיר.
- אכיפת בעלים בזמן מצב פעיל: persistent preferred HOME, הגבלת DISALLOW_APPS_CONTROL (חסימת עצירה כפויה/השבתה/ניקוי ברירות מחדל מהגדרות) וחסימת הסרת מנעול עצמה, עם ספר בעלות הפיך ואכיפה מחדש בהדלקה ובחזרה ללאונצ׳ר. יציאה חוקית בתוך מנעול עם סיסמת מנהל ושחזור מלא משחררים בדיוק את מה שהמצב הוסיף. זה לא בלתי־ניתן־לביטול מוחלט: בעלות מכשיר עדיין ניתנת להסרה בדרך החוקית של מנעול, בידי מנהל אחר או באיפוס/שחזור יצרן, ואכיפת Profile Owner מכסה את הפרופיל המנוהל בלבד. בלי בעלות נשארת בקשת ROLE_HOME רגילה.
- סריקת Wi-Fi: חלון הרשתות המשותף ללאונצ׳ר/תפריט צף/הגדרות מעניק עם Device/Profile Owner את הרשאות המיקום/NEARBY_WIFI_DEVICES בשקט ומפעיל שירותי מיקום כבעלים; בלי בעלות מבקש הרשאה בהקשר בחלון עצמו. מוצג מצב "סורק…", ממתינים לתוצאות אמיתיות (EXTRA_RESULTS_UPDATED), כשל/הגבלת תדירות של Android מוצגים בבירור עם תוצאות קודמות וניסיון חוזר אוטומטי אחד אחרי כ־20 שניות, ו"לא נמצאו רשתות" מופיע רק אחרי סריקה שהושלמה. לא נבדק במכשיר.
- Bluetooth בתפריט הצף/קיוסק: עם Device/Profile Owner הרשאות BLUETOOTH_SCAN/CONNECT (Android 12+, בלי מיקום) מוענקות בשקט לפני פתיחת החלון/לחיצת האריח; בלי בעלות מתבקשות בהקשר בחלון עצמו. מתג ההפעלה לא נחסם בגלל הרשאת סריקה, המצב מתרענן משידורי המערכת, ושגיאה ברורה מוצגת רק אם Android באמת דחתה. אותו חלון משמש תפריט צף רגיל, שכבת קיוסק יחיד, קונסולה וקיוסק מרובה. לא נבדק במכשיר.
- אריחי התפריט הצף: בפתיחת התריס בעלות מכשיר/פרופיל מעניקה בשקט את הרשאות הריצה של האריחים (Bluetooth, מיקום, מצלמה לפנס, Wi-Fi קרוב, טלפון). Wi-Fi/Bluetooth מאומתים בסקר מצב אמיתי עד 5 שניות ומדווחים כשל רק אם המצב לא הגיע ליעד; מצב טיסה וחיסכון סוללה מנסים נתיב בעלים (setGlobalSetting, כולל low_power) ואז כתיבת הגדרה מאובטחת, עם סקר עד 8 שניות; נקודה חמה משתמשת בקונפיגורציית ה־AP האמיתית; מיקום מאומת בקריאה חוזרת; סיבוב/בהירות מנסים הענקת WRITE_SETTINGS כבעלים. בלי בעלות, Android עדיין חוסמת חלק מהמתגים (Wi-Fi ב־Android 10+, מצב טיסה/חיסכון סוללה בלי WRITE_SECURE_SETTINGS, נקודה חמה לפי יצרן/מפעיל, נא לא להפריע בלי גישת מדיניות) וההודעה אומרת זאת במדויק. לא נבדק במכשיר.
- הפיכות חסימות והרשאות: כיבוי מתג הגבלה (מיקום, Wi-Fi, Bluetooth, מצב טיסה, נקודה חמה ודומים) משחרר את כל מקורות מנעול (ידני/פריסט/מרחוק) ולא רק את הידני, עם אימות Android לפני ניקוי ספר הבעלות; ביטול חסימת מיקום גם מפעיל שירותי מיקום כבעלים ומעניק שוב הרשאות מיקום. מנהל ההגבלות עובד גם עם Profile Owner. באתחול ובמרכז ההרשאות בעלות מעניקה בשקט כל הרשאת ריצה מסוכנת מוצהרת ומנסה גם WRITE_SETTINGS; הרשאות מיוחדות/תפקידים עדיין דורשים את מסך האישור המדויק של Android ולא נטען שאושרו בשקט. לא נבדק במכשיר.
- אפליקציות מוסתרות — ביקורת מלאה (2026-12-20): ניהול אפליקציות/הגנה עצמה, בקרת הורים, תזמון שעות, מכסות, אזורי מיקום, נעילת אפליקציות, DNS לפי אפליקציה, הגדרות לאונצ׳ר/קונסולה/קיוסק, ניהול מרחוק ומרכז עדכונים טוענים כולם עם MATCH_ALL ומציגים תג „מוסתרת” בבוררי האפליקציות; מסכי בית/קונסולה/קיוסק עצמם מסננים מוסתרות מהמשתמש. תוקן שורש ההיעלמות: אפליקציה מוסתרת עלולה להיעדר משאילתת ה־launcher גם עם MATCH_ALL, ולכן קטלוג הלאונצ׳ר, נעילת אפליקציות, DNS, ניהול אפליקציות (כולל מסנן ברירת המחדל „מסך הבית”), בקרת הורים וחישוב „מותר רק בחלון” מאחדים עכשיו את רשימת המוסתרות מרשימת המותקנות MATCH_ALL. נוסף תג מוסתרת גם במסך חסימת הסרה, בדיאלוג פרטי אפליקציה, ברשימת אפליקציות מערכת שהוסתרו בבקרת הורים, ברשימת עדכונים מוחרגים ובסיכום מצב אישי. הצגה ידנית ומרחוק עובדת גם בלי רשומת מצב־מקורי ביומן (הצגה מפורשת תמיד מציגה), ובעלות פרופיל מוכרת בניהול אפליקציות/בקרת הורים/פקודת אפליקציה מרחוק. תזמון/מכסה/אזור משעים (suspend) ולא מסתירים: יומן הבעלות שומר את החבילה, סוף חלון משחרר רק את ההשעיה של התזמון, והסתרה ידנית נפרדת נשארת בדיוק כפי שהייתה; חסימה ידנית אחרת אינה נפתחת. שחזור מלא לא שונה: הוא סורק MATCH_ALL, מציג מחדש כל מוסתרת ומאמת לפני ניקוי היומן. לא נבדק במכשיר — לבדוק הסתרת אפליקציה ואז הופעתה עם תג בכל המסכים שלמעלה, הצגה מחדש מכל אחד, ותזמון על אפליקציה מוסתרת לגמרי עד סוף חלון.
- לא נבדק במכשיר. לבדוק בטלפון: הפעלת שלושת המצבים עם ובלי בעלות, סירוב לדיאלוג הבית, הסתרת פס סטטוס/ניווט, חזרה מאפליקציה מאושרת ב־Home/Back/מחוות, כיבוי ידני/סיסמה/מרחוק/סוף תזמון/שחזור מלא, הדלקה עם מצב פעיל/חלון פעיל/בלי מצב, ומהירות עלייה אחרי פתיחת נעילה ראשונה.

## מה בפנים
- אפליקציות מערכת חיוניות אינן נחסמות (2026-12-20): בוטלה האפשרות להסתיר/להשעות/להשבית אפליקציות חיוניות (הגדרות, SystemUI, שירותי Google, לאונצ׳ר/חייגן/הודעות/מקלדת נוכחיים, אפליקציות persistent, מנעול עצמה). השער מרכזי (`isEssentialPackage`): ניהול אפליקציות, השעיה ידנית, ניטור נגישות, תזמון/מכסה/אזור מיקום/פריסט ופקודת ניהול מרחוק אינם יכולים להכניס חיונית לחסימה, והשעיה ישנה של חיונית משוחררת ב-reconcile. שחרור חסימה קיימת (הצגה/הפעלה/המשך) תמיד אפשרי. מתגי חנות Play הייעודיים נשארו כפי שהיו. לא נבנה/לא נבדק במכשיר — לבדוק ניסיון הסתרה/השעיה/השבתה של הגדרות/SystemUI/לאונצ׳ר נוכחי מקומית ומרחוק, ותזמון שכולל חיונית.
- פתיחה בהדלקת מכשיר (2026-12-20): מנעול נפתחת מיד ב-BOOT_COMPLETED — מסך הבית של מנעול כשמצב לאונצ׳ר/קיוסק פעיל, אחרת האפליקציה הראשית. בלי הרשאת שכבת־על (חסימת פתיחה מרקע ב-Android 10+) נשלחת התראת מסך־מלא שנעלמת כשהמסך נפתח. לא נבנה/לא נבדק במכשיר.
- הפעלת מכשיר אחר בלי מחשב פושטה (2026-12-20): שלושה שלבים בלבד — אותו Wi-Fi, פתיחת צימוד ניפוי אלחוטי בטלפון השני, והזנת קוד בן 6 ספרות. כתובת ה-IP ויציאות הצימוד/החיבור נמצאות אוטומטית בגילוי mDNS (עם סינון נקודות הקצה של הטלפון הנוכחי), בלי שדות IP/יציאה ובלי בחירת מצב במסך הראשי; IP/יציאות ידניים, מצב 5555 ישן ואבחון עברו למתג „מתקדם”, ואפשר להדביק IP:יציאה שמתפצל לבד. אפשרות USB-OTG הלא־נתמכת הוסרה מהמסך. לא נבנה/לא נבדק במכשיר.
- design-132: פלטת כחול-סגול, גרדיאנט, זכוכית, פינות גדולות, מתגים זוהרים, בלי סמל סוני/PS5 בממשק.
- fix-132/netfree: הסרה והתקנת תעודות NetFree אוטומטית אחת אחרי השנייה.
- תעודות NetFree (2026-12-19): לפי ויקי נטפרי הרשמי יש 10 תעודות אחידות בשני סטים של 5 — X2 לגרסה החדשה ו־united ללקוחות RL שטרם עברו — ועוד תעודה יחידה ישנה (netfree-ca.crt) ללקוחות בודדים בגרסה הישנה לגמרי. העדכון מוריד את כל 10 האחידות (RSA/Ed25519/P-256/P-384/RSA-2037 בכל סט) כדי לכסות את שני סוגי הלקוחות, מתקין ומאמת אחת־אחת כ־Device/Profile Owner ורק אז מסיר ישנות; בלי בעלות תור ידני במתקין Android אחת־אחת. הורדה חלקית נכשלת כולה בלי התקנה. לא נבנה/לא נבדק במכשיר.
- fix-132/password: מחיקת סיסמת מנהל בלי הקלדה לא קורסת (issue #73).
- fix-132/launcher: הפרדת לאונצ'ר/קיוסק/אפליקציה אחת, מעבר בין מצבים ואפליקציות.
- פעולות שקטות במנהל מערכת עמוק (Device/Profile Owner): התקנת APK/ארכיון, עדכון אפליקציות ממרכז העדכונים, עדכון עצמי של מנעול והסרת אפליקציות מתבצעים בשקט דרך PackageInstaller (INSTALL_REASON_POLICY + USER_ACTION_NOT_REQUIRED) בלי בקשת אישור. בלי בעלות עמוקה: נפילה חיננית לאישור Android רגיל.

## ארגון מדויק
- בית: למעלה־שמאל כמו 1.3.2 — סמל מנעול אדום (סיסמאות) ליד גלגל ההגדרות, ואחריו מידע. מצב ההגנות פעיל/לא פעיל ראשון, מתחתיו הגדרות (כל הניהול בלבד), מתחתיו מועדפים, מתחתיו מרכז עדכונים (2026-12-19).
- הפרדת תפריטים (2026-12-19): הגדרות למטה בבית, מעל מועדפים/עדכונים, מכילות רק ניהול — כל הקטגוריות (כולל לאונצ׳ר/קיוסק ברשימה הרגילה), הקמה והרשאות, כל ההרשאות והגדרות החובה (ניהול והרשאות של מנעול — מניעת הסרה + שחזור מלא — נמצאים רק בתוכו, לא ככרטיס נפרד בהגדרות; 2026-12-20) ותקינות המכשיר. סיסמאות נמצאות מאחורי סמל המנעול למעלה, והדברים שלא רלוונטיים לניהול (מראה/שפה: AMOLED, תיבות סימון, עברית, צד פקדים, סגירה אוטומטית, הודעה לאחר אתחול) עברו לתוך תפריט הסיסמאות; הם נשארים גם בתפריט גלגל השיניים למעלה־שמאל, שנשאר כמו ב־1.3.2. שום דבר לא נמחק. מועדפים בבית מיד מעל מרכז העדכונים. תפריט החירום הוסר מהבית (2026-12-20). לא נבנה/לא נבדק במכשיר.
- קטגוריות ההגדרות שהיו בתוך תפריט ההגנות ירדו לתוך הגדרות, במדור נפרד למעלה.
- הקטגוריה שהייתה „הגנה עצמית ושליטה מרחוק” נקראת עכשיו „מכסת זמן לאפליקציות” ונפתחת ישירות לתוכן המכסות, בלי כרטיס או מדור מתקפל באמצע. המכסות הועברו לשם מלוחות הזמנים (בלי כפילות), ונעילת אפליקציות עברה לניהול וחסימת אפליקציות ותוכן כדי שלא תימחק. ניהול מרחוק נשאר רק בתפריט שמאל למעלה. לא נבנה/לא נבדק במכשיר.
- כל הגדרות הקיוסק מרוכזות בהגדרות > לאונצ'ר וקיוסק, לא בתפריטים בחוץ. הכניסה אליהן רק מהרשימה הרגילה של הקטגוריות בהגדרות: הוסרו כרטיס הלאונצ׳ר מהבית והמדור הנפרד בתחתית ההגדרות (2026-12-19).

## איחוד חפיפות
- ManulHomeScreen ו-StageNineScreens: מיזוג תלת-כיווני מול בסיס 1.3.1, בלי קונפליקטים.
- שאר קבצי fix דרסו רק קבצים ש-design לא שינה; קבצי design נשמרו היכן ש-fix לא נגע.

## סריקה סטטית
- סוגריים מאוזנים בכל 18 קבצי Kotlin.
- אין colors בתוך lambda של מתג; DnsSwitchRow עם onCheckedChange בשם.
- אין הפניות עצמיות ב-ManulPalette.
- אין כתיבה למפתח הבחירה המשותף הישן stage9_selected_app (קריאת גיבוי בלבד).
- צבע קשיח יחיד מחוץ ל-Theme: גוני טפט ב-StageNineScreens (מהעיצוב).
- לא נבדק בבנייה/מכשיר. לפני פרסום: בנייה, בדיקות, ובדיקת מכשיר לתעודות, סיסמה, מעברי לאונצ'ר וארגון הבית.
- שלושת מצבים בהגדרות קיוסק: קונסולה, קיוסק לאפליקציה אחת, קיוסק לכמה אפליקציות; אחד פעיל בלבד, יציאה בטוחה משחררת Lock Task וחוזרת לבית רגיל, כרטיסי זכוכית בעיצוב החדש.
- תפריט צף (KioskFloatingMenu.kt) הוא תריס הגדרות מהירות עצמאי, לא מעבר מצבים: כפתור זכוכית כחול-סגול "הגדרות מהירות" מעל כל הלאונצ׳רים פותח תריס מלמעלה עם הבקרות שהופעלו בהגדרות הקיוסק בלבד (הדלקה/כיבוי Wi-Fi ו-Bluetooth עם פאנלי הרשתות/המכשירים הקיימים, סלולר, מיקום, נא לא להפריע, פנס, מדיה, מחווני בהירות ושמע, סגירת אפליקציה וכיבוי/אתחול), בלי סיסמה כמו בהגדרות המהירות של המערכת. מעבר בין מצבים נעשה רק בהגדרות הקיוסק. הגדרות ויציאה בטוחה בתחתית התריס נשארות בשער סיסמה ואין נתיב ישיר: מנהל — יציאה בטוחה ובחירה בין הגדרות קיוסק להגדרות ראשיות בחוץ; קיוסק — הגדרות קיוסק בלבד במושב מוגבל, ולא יכול לצאת החוצה. אם אותה סיסמה הוגדרה לשני התפקידים, מנהל גובר. הזכויות עוברות ל-MainActivity בטוקן חד-פעמי בזיכרון (60 שניות). אם לא הוגדרה שום סיסמה, הגדרות/יציאה מסורבות בלי לפתוח הגדרות.

- תפריט צף: בהגדרות קיוסק לחצן "הוספת אייקונים לתפריט הצף" (Wi-Fi, Bluetooth, סלולר, מיקום, נא לא להפריע, פנס, בהירות, שמע, מדיה, סגירת אפליקציה, כיבוי/אתחול; stage9_qs_tile_*). רק אייקון שהופעל מופיע אוטומטית בתריס בתוך מצב קונסולה/קיוסק; ברירת מחדל כבוי ומה שלא הופעל לא מופיע. לחיצה על בקרה מופעלת מותרת בלי סיסמה; הגדרות ויציאה נשארות בשער סיסמת קיוסק/מנהל.
- פנס בתפריט המהיר של הלאונצ'ר: כיבוי מחזיר מצב "כבוי" באמת (setFlashlight מחזיר את המצב שנוצר, לא הצלחה בוליאנית), כך שהדלקה חוזרת מיד אחרי כיבוי עובדת; אין כיבוי מיותר מ-onDispose אחרי כיבוי ידני, כשל חולף CAMERA_IN_USE מנוסה שוב פעם אחת, ומועדף פלאש אחורי. לא נבנה/נבדק במכשיר — לבדוק הדלקה/כיבוי/הדלקה מהירה בקונסולה, בקיוסק ובשכבת קיוסק יחיד.
- חיסכון סוללה, מצב טיסה ונקודה חמה בתפריט המהיר: שלושתם בלי API ציבורי, ולכן כל אריח מנסה את כל הנתיבים ברקע ומדווח הצלחה רק אחרי בדיקת מצב אמיתי (עם "מפעיל…" בינתיים). חיסכון סוללה דרך הגדרת low_power הגלובלית שהמערכת עוקבת אחריה (WRITE_SECURE_SETTINGS מהמתקין), כולל ניקוי low_power_sticky בכיבוי, ולא רק הרפלקציה החסומה של PowerManager. מצב טיסה דרך DevicePolicyManager.setGlobalSetting כבעל מכשיר/פרופיל, אחרת כתיבת AIRPLANE_MODE_ON עם WRITE_SECURE_SETTINGS; נעילת מצב טיסה פעילה מדווחת במפורש ולא נעקפת. נקודה חמה דרך HotspotToggle הקיים (TetheringManager ב-Android 16, WifiManager נסתר, wifi_ap_on, ניסיון חוזר עם Wi-Fi כבוי). לא נבנה/נבדק במכשיר — לבדוק הדלקה/כיבוי של שלושתם בקונסולה ובקיוסק, עם ובלי בעלות מכשיר.
- ניהול זמנים (StageTenScreen): כשנבחר מצב קונסולה/קיוסק מרובה/קיוסק יחיד (לא רגיל ולא ללא שינוי) בלוח שבועי/מצב אישי המאוחד או באזור מיקום, מופיע גם שם לחצן "הוספת אייקונים לתפריט הצף" כמו בהגדרות קיוסק — אותו קטלוג ואותם מפתחות stage9_qs_tile_*, כך ששני המקומות תמיד מסכימים.
- אייקון הגדרות (גלגל שיניים זכוכית) למעלה בתוך כל מצבי קיוסק/קונסולה (קונסולה, אפליקציה אחת, כמה אפליקציות): לא פותח הגדרות ישירות, אלא דרך אותו שער סיסמה — מנהל בוחר הגדרות קיוסק או ראשיות, קיוסק רק הגדרות קיוסק מוגבלות, ובלי סיסמה מוגדרת מסרב.

- שורה עליונה נקייה וקטנה בקונסולה: רק הכול/משחקים, חיפוש, הגדרות וחשבון Google בצד ימין. Wi-Fi/Bluetooth וכל השאר רק בהגדרות ובתפריט הצף.
- רקעי לאונצ'ר אמיתיים: תמונות אמיתיות כטקסט Base64 ב-assets/wallpapers/*.b64.txt (JPEG 1024px, נטענות ומפוענחות בזמן ריצה עם מטמון) מחליפות את הטפטים המצוירים בכל המצבים — קונסולה, אפליקציה אחת, קיוסק לכמה אפליקציות ומגירת אפליקציות; בחירת טפט בהגדרות מציגה רק את שתי התמונות, אינדקסים ישנים 2..7 ממופים בזוגיות, תמונה מותאמת אישית ו-AMOLED עדיין גוברים, והכהייה עדינה בלבד כדי שהתמונה תיראה. שורה עליונה נקייה גם בקיוסק לכמה אפליקציות: גלולת זכוכית קטנה עם שעון/תאריך/פרשה וסוללה רק אם הופעלה, בלי סטטוס Wi-Fi/סלולר וכרטיס גדול; בתצוגת multi_home הוסרו כותרת/תאריך/פרשה/יציאה כפולה, נשאר כפתור חזרה קטן וכפתורי זכוכית מעל התמונה.
- שמונה רקעי לאונצ'ר שונים בצבעים: אגם הזוהר, גלי משי, מפל ביער (ירוק), שקיעה בחוף (כתום), הר מושלג בלילה (כחול כהה), אגם סתיו (אדום־צהוב) — שש תמונות Base64 ב-assets/wallpapers — ועוד שני גרדיאנטים בקוד: זהב לילה וורוד ערפל. בחירת רקע בהגדרות קיוסק ובמסך הקונסולה מציגה את כל השמונה עם שמות בעברית/אנגלית; `MANUL_WALLPAPER_COUNT=8`, אינדקסים ישנים עוטפים לפי 8.

- לאונצ׳ר: בוטלה האפליקציה המודגשת מתחת לרשימה; האפליקציה עצמה ברשימה מודגשת, מתחתיה שם וכפתור כניסה.

- קטגוריות הכול/משחקים קיימות רק בלאונצ׳ר הקונסולה. קיוסק לכמה אפליקציות מציג רק רשימת אפליקציות מאושרות, בלי קטגוריות ובלי שורת קטגוריות למעלה; L1/R1 מחליפים קטגוריה רק בקונסולה.

- סופי: הכול/משחקים רק בקונסולה. הוסרו קטגוריות וסינון שיוך מקיוסק כמה אפליקציות, אפליקציה אחת, אתר נעול ומגירה — שם רק הרשימה עצמה (מאושרות/אפליקציה נבחרת/אתר/חיפוש מלא), ושיוך הכול/משחקים/כלום משפיע על תפריטי הקונסולה בלבד.

- ניהול זמנים: לחיצה על זמן התחלה/סיום פותחת שעון, בחירת שעה עוברת אוטומטית לדקות, ובחירת דקות (לחיצה או סיום גרירה) מאשרת אוטומטית בלי לחצן אישור נוסף.
- סיסמה בכל מקום: נפתחת מיד ממוקדת על מקלדת מספרים (אפשר לעבור ל-ABC), ובסיום אישור ישיר מכפתור האישור במקלדת עצמה.

- לחיצה על כרטיס מצב קונסולה/קיוסק בהגדרות קיוסק פותחת את תפריט אפשרויות המצב (אייקוני תפריט צף, רקעים, אפליקציות); אייקוני תפריט צף נוספו גם לפאנל קיוסק לכמה אפליקציות.

## App-picker placement coordination
- Console: assignment button ("Add apps and assign to All / Games / None") and console-Home app choice are at the top of the kiosk/console settings panel under "Apps in console mode"; the duplicate assignment list was removed from general Settings.
- Multi-app kiosk: "Add approved apps (N selected)" button at the top of its panel opens the searchable approved-apps list; the buried inline list was removed.
- Single-app kiosk: app choice remains at the top of its panel, now with an explicit heading.

- ניהול זמנים מאוחד: מדור אחד "לוח שבועי ומצב אישי" ועורך אחד (ימים, שעות, אפליקציות, מצב בית, הגבלות Wi-Fi/Bluetooth/תאריך־שעה, אייקוני תפריט צף). טופס המסלולים האישיים הנפרד הוסר; מצבים אישיים שמורים שלא צמודים ללוח נשארים באותה רשימה עם החל/מחיקה, וצמודים נערכים דרך הלוח. הנתונים הקיימים נשמרים באותן טבלאות, ההגבלות על שורת המצב האישי המקושרת.

- כל בחירת שעות/דקות בגלגל שעון אנלוגי אוטומטי (שעה→דקות→אישור): טווחי לוח שבועי ומשך מכסת זמן יומית; אין הקלדת שעות באף תפריט.

- תיקוני חיכוך UX/אבטחה: הוסר ה-ControlShade הישן מ-ManuHomeScreen ומ-StageNineScreens (כולל יציאה/הגדרות ישירות בלי סיסמה); כל מחוות הקצה/הקשה משולשת/MODE/START מנותבות רק לתפריט הצף (`expandRequest`), ויציאה/הגדרות רק דרך שער הסיסמה שלו (מנהל בוחר קיוסק/ראשי ויכול לצאת, קיוסק רק הגדרות קיוסק מוגבלות). גם Back בקונסולה וכפתור בחירת האפליקציה בקיוסק יחיד פותחים את שער הסיסמה, לא הגדרות ישירות, וה-callback הישיר `onOpenSettings` הוסר מהלאונצ'ר.
- מושב `kioskSettingsOnly` (סיסמת קיוסק) נעול בהגדרות קיוסק: מתחיל ומתהדק ל-settings/app_assignments/console_editor, לא בורח לסקירה (overview), מגירה, קונסולה או אתר נעול (כולל מעבר אוטומטי למסך חיצוני), חזרה (Back/B/כפתור עליון) סוגרת את המושב (במחוות Back מתת-מסך חוזרים קודם להגדרות), ו-SELECT/MODE/L1/R1 נבלעים בלי פעולה. אין מחוות תריס ואין תפריט צף במושב מוגבל.
- אריחי סלולר/מיקום/נא לא להפריע (בלי גישת מדיניות)/בהירות (בלי גישת כתיבה)/מדיה (בלי גישת מאזין) בתפריט הצף לא פותחים הגדרות Android בלי מנהל; במקום זאת מוצגת הודעה "לא זמין בקיוסק. נדרש מנהל כדי לפתוח הגדרות Android." נא לא להפריע עם גישה קיימת עדיין מתחלף ישירות.
- סמלים: `kioskFloatingIconEnabled` הלא-פתור נעלם עם מחיקת ה-ControlShade; נוסף פרמטר `hebrew` ל-SingleKioskPanel (ומועבר מהקורא); הוסר ייבוא `material3.TextButton` מ-StageNineScreens כך ש-TextButton הוא העטיפה המעוצבת מ-Theme.kt כמו בשאר הקבצים.
- Power בתפריט הצף מופיע רק כש-`stage9_qs_tile_power` פעיל; הוסר ה-legacy `stage9_allow_power_off` (קריאה, פרמטר, קבוע, מצב ומחרוזות).
- ביקורת UX מקצועית: כפתור מושבת לא נראה פעיל, טקסט קטן הוגדל, כותרת בית קריאה גם במצב בהיר, Backspace לא מוציא מהגדרות, ניגודיות כפתור ראשי שופרה, "השאר מצב קיים" בניהול זמנים, אישור שעון פעיל לשמירת דקות קיימות, לוח נשמר כבוי מדווח במפורש, מדור לוח פתוח בכניסה, תווית ABC ברורה בסיסמה, ואייקוני תפריט צף מסומנים כהגדרה כללית מיידית.

## Location permission + Israel map
- Location permission no longer opens app-details in a new task (that cancelled the pending Home-app role request); background location is requested in-task via the system permission flow.
- Geofence zones are chosen on a lightweight offline Israel map (drawn outline + cities, no tiles/weight): tap a point, slide radius בית/שכונה/עיר/אזור רחב. No numeric latitude/longitude/radius entry.
- אזורי מיקום: מתג שעות פעילות אופציונלי לכל אזור (גם קיים וגם חדש). כבוי (ברירת מחדל) = האזור פעיל תמיד בתוך הגבול; דלוק = בחירת התחלה/סיום בגלגל שעון אנלוגי בלבד, כולל חלון לילה חוצה חצות (למשל 22:00–07:00), והאזור מוחל רק בתוך השעות. נשמר ב-DB v7 (מיגרציה 6→7, אזורים קיימים נשארים תמיד), וגבול השעה הבא מתוזמן עם שאר גבולות הלוח.

- אזורי מיקום בדיוק כמו הוספת לוח זמנים: כפתור "+ הוסף אזור מיקום" פותח עורך, אפשר להוסיף כמה מקומות ("+ הוסף מקום", מפת ישראל לכל מקום) וכמה טווחי שעות פעילות ("+ הוסף טווח שעות", גלגל שעון), ולחזור ולהוסיף כמה אזורי מיקום שרוצים. רשימת האזורים מקובצת לפי אזור (מקומות + טווחים בסיכום) עם מתג/עריכה/מחיקה כמו לוחות שמורים. נשמר ב-DB v8 (מיגרציה 7→8: groupId + activeRanges; אזורים קיימים הופכים לקבוצת מקום אחד עם החלון הקיים).
- אישור/שמירה ברור בכל מקום, אותו דבר בכולם: לוח זמנים, מכסת זמן ואזור מיקום נפתחים ב-"+ הוסף" לעורך, ובתחתית תמיד גלוי "אישור ושמירת לוח/מכסה/אזור" עם ביטול לצידו — לא קבור בגלילה. מכסה קיבלה גם עריכה כמו לוח ואזור.

- נגישות: שלושה שירותים נפרדים (הגדרות ומגירה, WhatsApp, מדיה ומילות מפתח), כל אחד מאושר בנפרד בהגדרות Android. בדיקת הסטטוס החדשה (`AccessibilityStatus.kt`, `isManulAccessibilityServiceEnabled`) מפענחת את רשימת השירותים המופעלים ל-ComponentName ולכן מקבלת גם צורה ארוכה וגם מקוצרת (`com.manul.lock/.Service`), ובודקת גם את רשימת AccessibilityManager — קודם השוואת מחרוזת מדויקת לצורה הארוכה בלבד יכלה להציג שירות מאושר כ"לא פעיל/כבוי". כל הקריאות בקבצי release-132 עברו לבדיקה החדשה; בדיקת ההקמה בודקת את שירותי מנעול עצמם ולא רק את דגל הנגישות הכללי; הגנות שלב חמש במסך הבית פעילות רק כשהמתג דלוק וגם שירות ההגדרות מופעל. במסכי הנגישות נוספו הסבר על שלושת האישורים הנפרדים וכפתור רענון סטטוס (הסטטוס גם מתרענן ב-ON_RESUME). שים לב: `isAccessibilityServiceEnabled` הישנה ב-ParentalControlAccessibilityService.kt (מחוץ לתת-קבוצת release-132) עדיין משמשת את AccessibilityWatchdogService ו-SupabaseManagedCommand ב-main — מומלץ להחליף גם שם את גוף הפונקציה באותה בדיקה חסינה לפני פרסום.

- מוני דומיינים DNS רק להצגת מספר: המספר נשמר בטעינת הרשימה (`dns_filter_list_count_<category>`, נכתב ב-DnsFilterListWorker מהערך ש-DnsBlocklistStore.save מחזיר), והמסך רק קורא את המספר השמור — בלי קריאת רשימות, סריקה או חישוב ייחודיים בפתיחה/מתג. סה"כ הוא סכום המספרים השמורים של הקטגוריות הפעילות. רשימה שהורדה בגרסה ישנה בלי מספר שמור מציגה "—" עד הרענון הבא (בלי אזהרת 0 שגויה); בלי רשימה מורדת מוצג גודל ה-seed המובנה. הוסרו count/countUniqueEnabled הכבדים מ-DnsBlocklistStore; DnsBlocklistStore.kt ו-DnsFilterListWorker.kt הובאו מ-main (network-fix) לתוך release-132.

- חסימת פרסומות: קטגוריית DNS "פרסומות ומעקב" (`ads_trackers`) עם מתג הפיך כבוי כברירת מחדל במסך הסינון (וגם בשיקוף מרחוק) — הדלקה חוסמת, כיבוי משחרר מיד דרך רענון המדיניות מאירוע שינוי ההעדפה, בלי מצב תקוע. הרשימה היא HaGeZi `pro.mini-onlydomains.txt` (פרסומות/מעקב, גרסת mini לנייד) מהמקור הרשמי עם גיבוי jsDelivr, מתרעננת בלילה ובידנית; seed מובנה של 31 רשתות פרסום/מעקב מוכרות חוסם גם לפני ההורדה הראשונה ומתאחד לכל רשימה מרועננת. המונה תצוגה בלבד מהמספר השמור בטעינה, ודומייני קישוריות חיוניים פטורים מהקטגוריה הזאת כדי לא לשבור חיבור.

## Full-traffic engine (מנוע תנועה מלא)
- New opt-in switch in the DNS screen (`dns_filter_full_traffic`): routes 0.0.0.0/0 + ::/0 through the local VPN (IPv4-only fallback if the device rejects an IPv6 tunnel) and proxies TCP/UDP in userspace (`FullTrafficEngine.kt` + `TrafficPacketCodec.kt`), instead of DNS-only filtering.
- Every connection is checked before opening: per-app mode (חסום = no internet at all, now enabled in the UI and auto-enables the engine; פתוח = bypass via addDisallowedApplication; מסונן = checked), destination domain learned from forwarded DNS answers and/or TLS SNI / HTTP Host of the first stream bytes, evaluated with the existing policy (categories, blacklist/whitelist, keywords, per-app domains, strict NetFree). This catches in-app CDN content (e.g. AliExpress) that DNS-only filtering missed.
- DNS on any resolver address is forced through the filter; DNS-over-TLS (853) and DNS-over-TCP are refused for filtered apps; QUIC (UDP/443) is refused for filtered apps so they fall back to TCP where SNI is visible. Blocked connections get RST/drop with a Hebrew reason in the DNS log.
- Performance: decision cache (30s), IP→domain cache from DNS answers, existing DNS answer cache/coalescing, per-flow mutex, window-aware sending, retransmission of unacked segments, idle timeouts, flow caps (512 TCP / 512 UDP).
- Honest limits: encrypted payloads are never opened — blocking is by connection domain, so content served from an allowed domain (or with encrypted SNI/ECH and no DNS-learned name) is not caught. ICMP and fragmented packets are dropped. Userspace proxying costs more CPU/battery than DNS-only mode. Not built/device-tested yet: first PR build + on-device test (browsing, AliExpress, calls/UDP, IPv6 network, blocked app, excluded app) required before release.
- NFC: פתיחה רק ב-NTAG 424 DNA עם SUN דינמי (PICC מוצפן AES + CMAC + מונה חד-פעמי) ואימות שרת; UID/קוד סטטי/תג רגיל נדחים במכשיר לפני כל רשת. מפתחות התג רק בשרת; מושב בזיכרון בלבד, עד 5 דקות, חד-פעמי לשערים רגישים (`consume`). שרת האימות עדיין לא פרוס: `MANUL_NFC_SUN_VERIFY_URL` ריק = כל הצמדה נדחית (fail-closed, בלי חלופה מקומית). מסך בהגדרות > הגנה > פתיחה ב-NFC, עם הסבר בעברית/אנגלית. חוזה שרת וציוד תג: `docs/NFC_NTAG424_SUN.md`. הרשאת NFC + uses-feature נוספו ל־Manifest ב־overlay. לא נבדק בבנייה/מכשיר/תג אמיתי.

## שיקוף הגדרות מרחוק מלא (אפליקציה שלמה בתוך אפליקציה)
- לא שידור מסך: כל הגדרות המכשיר הנשלט מופיעות אצל המנהל כפי שהן אצלו — הגנות, הגנות מערכת/נגישות, תצוגה, סינון DNS וקטגוריות, לאונצ'ר/קיוסק (כולל רקע, עמודות, אתר קיוסק), אפליקציות (השהיה/הפעלה/הסתרה/הצגה), לוחות זמנים (מתג לכל לוח), עדכונים וכללי. קטלוג אחד (`RemoteSettingsMirror.kt`) מגדיר מה מדווח ומה ניתן לעריכה; סודות (סיסמאות, טוקנים, מפתחות) לעולם לא מדווחים ולא נכתבים מרחוק.
- אחרי הצימוד הראשוני (אישור מקומי אחד + מנהל ראשי) אין אישור במכשיר על כל שינוי: עריכה נכנסת לטיוטה, "שמירה ושליחה" שולחת מנה אחת, והמכשיר מחיל אוטומטית ומאשר כל שינוי בנפרד (בוצע ואושר / ממתין / נכשל / נדחה / פג תוקף, עם מועד סיום התור).
- תור 48 שעות: שינוי שנשלח כשהמכשיר לא מחובר מחכה בשרת עד 48 שעות ומוחל בחיבור הבא; ביטול הרשאת מנהל מבטל ממתינים. תוקן חלון `issuedAt` בפקודות מ־5 דקות ל־48 שעות — קודם כל פקודה שחיכתה בתור נדחתה כפגת תוקף.
- כל הגדרה משוקפת נכתבת במכשיר עם אימות קריאה חזרה לפני אישור ביצוע; הגדרות DNS מפעילות מחדש את מנהרת ה־VPN (או עוצרות אותה בכיבוי ראשי), בלי להתחיל VPN שלא אושר מקומית מעולם.
- קבצים: `RemoteSettingsMirror.kt` חדש; `SupabaseManagedCommand.kt` הובא מענף release/1.3.2 עם `setting_value`/`schedule_toggle`/הסתרת אפליקציה; צילום מצב ב־`SupabaseRemoteManagementService.kt` כולל `settings.mirror`; מסך המנהל מרנדר את הקטלוג לפי מדורים.
- לא נבנה/לא נבדק במכשיר: חובה בדיקת שני מכשירים — צימוד, שינוי מכל מדור, מכשיר כבוי/מנותק וחיבור אחרי שעות, כשל מכוון, וביטול הרשאה עם תור ממתין.

- שליטה מרחוק בלי סריקה מתמדת: הוסרה לולאת ה־polling של 15 שניות מ־`SupabaseRemoteManagementService`. המכשיר מסנכרן פעם אחת כשהשירות עולה ואז יושב ריק (בלי טיימר/wakelock/רשת) עד להתעוררות push: Supabase שולח FCM data-only שקט (`{type: remote_sync}`) דרך Edge Function `notify-remote-sync` שמופעלת מ־Database Webhooks על פקודות/הודעות חדשות, המכשיר מתעורר ומחיל אוטומטית בלי אישור (אחרי צימוד ראשוני), תור 48 שעות נשמר. קבצים: `RemotePushWakeup.kt`, `ManulFirebaseMessagingService.kt`, `registerPushToken` ב־`SupabaseRemoteRepository.kt` (הובא לתיקייה), מיגרציה 014 (טוקנים, לא הוחלה), `supabase/functions/notify-remote-sync/`, תלות firebase-messaging. חסר ל־FCM: פלאגין google-services (הפרויקט, `google-services.json` והצהרת ה־Manifest כבר קיימים) + אישור מיגרציה 014 + פריסת פונקציה וסודות + webhooks — פירוט ב־`REMOTE_PUSH_FCM.md`. עד אז שינוי מרחוק מוחל רק בפתיחת אפליקציה/רענון; לא לפרסם לפני בדיקת push בשני מכשירים.
- חסימת כיבוי/עצירת מנעול דרך ההגדרות: מתג הפיך "חסימת כיבוי/עצירת מנעול דרך ההגדרות" בהגבלות התקנה והסרה (`block_app_stop_settings`, `AppStopBlock.kt`). בעל מכשיר מפעיל `DISALLOW_APPS_CONTROL` דרך ספר המקורות הידני (כיבוי משחרר רק את המקור של מנעול, לא הגבלות מלוח/מרחוק/מנהל אחר; ההגבלה של Android חלה על ניהול אפליקציות בהגדרות בכלל), ובלי בעלות שומר הנגישות של ההגדרות חוסם אילוץ עצירה/השבתה/ניקוי נתונים למנעול עצמה במידע אפליקציה. בלי בעלות ובלי נגישות ההפעלה נדחית בהודעה ברורה, לא הצלחה שקרית. כיבוי המתג תמיד אפשרי ומשחזר בדיוק את כללי מידע האפליקציה שהיו לפני ההפעלה (צילום מצב חד-פעמי); כשל באמצע מגלגל אחורה למצב הקודם. גם כפתור השחזור בבקרת הורים מבטל את החסימה, והיא משוקפת מרחוק (`apps_block_stop`) עם אכיפה אמיתית במכשיר, לא רק כתיבת העדפה. מגבלה בכנות: עצירה על ידי המערכת/יצרן, מצב בטוח, ADB ושחרור בעלות מכשיר אינם נחסמים על ידי המתג הזה.

## סיסמה ב־QR וב־NFC (שערי מנהל/קיוסק)
- QR חד־פעמי ומוגבל זמן: הנפקה בהגדרות סיסמה (רק אחרי אימות מנהל), בחירת מנהל/קיוסק ותוקף 5/15/60 דקות. הקוד חתום HMAC-SHA256 במפתח Android Keystore שלא יוצא מהמכשיר, מכיל רק היקף+תפוגה+nonce חד־פעמי — בלי סיסמה ובלי סוד סטטי. אימות בודק חתימה, תפוגה ושה־nonce הונפק במכשיר הזה, ושורף אותו בשימוש הראשון: צילום של הקוד עובד לכל היותר פעם אחת לפני התפוגה. קוד להיקף אחר נדחה בלי להישרף. כשלונות מוגבלים בנעילה כמו סיסמה. ביטול כל הקודים הפעילים מההגדרות; מחיקת סיסמת מנהל מבטלת הכול, מחיקת קוד קיוסק מבטלת קודי קיוסק.
- סריקה בכל שער סיסמה: צילום במצלמת המערכת או בחירת תמונה (ZXing core קיים, בלי הרשאת מצלמה ובלי העלאה). חובר לשער המנהל הראשי, לאימות בהגדרות סיסמה, ולתפריט הצף של הקיוסק (הגדרות: מנהל/קיוסק; יציאה: מנהל בלבד, קוד קיוסק לא יוצא).
- NFC באותם שערים: כפתור "פתיחה בתג NFC" — רק NTAG 424 DNA עם SUN דינמי ואימות שרת (היקף admin_settings/kiosk_exit), האישור נצרך מיד בשער ולא נשאר מושב עומד. עד פריסת שרת האימות (`MANUL_NFC_SUN_VERIFY_URL`) כל הצמדה נדחית fail-closed, בלי חלופה מקומית ובלי UID/קוד סטטי.
- קבצים: `security/QrGateToken.kt`, `QrGateUi.kt` חדשים; `PasswordModal` קיבל `gateAlternatives`; טקסט דחיית NFC שותף מ־`NfcUnlockScreen` (`nfcRejectionText`).
- לא נבנה/לא נבדק במכשיר: חובה בדיקה — הנפקה וסריקה מהדפסה/מסך שני, שימוש חוזר באותו קוד נדחה, קוד פג נדחה, קוד קיוסק לא יוצא מקיוסק, ביטול קודים, והצמדת תג אמיתי אחרי פריסת שרת.
- תיקון שגיאות `EXTRA_QR_PIN`/`EXTRA_NFC_PIN` (PR #74): הקבועים לא היו מוגדרים בשום מקום — לא ב-overlay ולא בענף release/1.3.2 (נסרקו 102 קבצי Kotlin בענף, 0 מופעים של הקבועים או של `KioskActivity`/`PasswordGate`). הוגדרו כקבועי top-level ב-`QrGateUi.kt` (`com.manul.lock.extra.QR_PIN`/`NFC_PIN`) + `PasswordGate` object לגישה מוסמכת, וב-companion של `KioskQuickDrawerActivity`, `ManulHomeActivity` ו-`MainActivity` עם אותם ערכים בדיוק. הערכים אינם PIN סטטי: QR הוא טוקן חד-פעמי שחייב לעבור `verifyAndConsume`, NFC הוא אישור שרת שחייב להיצרך ב-`NfcSessionManager`. שלושת ה-activities מסירים את ה-extras ב-onCreate/onNewIntent ולא מעניקים פתיחה מעצם הנוכחות שלהם (MainActivity/ManulHomeActivity exported) — אישור שער מוצג רק בתוך שער הסיסמה. סריקת דומים: שאר `EXTRA_*` ב-overlay מוגדרים (MainActivity, RemoteControl*, UpdateInstallReceiver, KioskEdgeOverlay בענף) או של Android.
- תיקון שגיאת `EXTRA_FORCE_ANSWER` (PR #74): הקבוע לא היה מוגדר בשום מקום — לא ב-overlay ולא בענף release/1.3.2 (נסרקו כל קבצי `app/src/main/java/com/manul/lock` בענף כולל launcher, 0 מופעים; גם חיפוש קוד במאגר החזיר 0). הוגדר באותו דפוס כמו `EXTRA_QR_PIN`/`EXTRA_NFC_PIN`: קבוע top-level ב-`QrGateUi.kt` (`com.manul.lock.extra.FORCE_ANSWER`) + `PasswordGate` object לגישה מוסמכת, וב-companion של `KioskQuickDrawerActivity`, `ManulHomeActivity` ו-`MainActivity` עם אותו ערך בדיוק. המפתח לבדו לא מעניק כלום — צרכן חייב לאמת את האישור/המושב שה-intent שייך אליו כמו בשאר שערי הסיסמה. סריקת כל ה-`EXTRA_*`: כל השימושים הלא-מוסמכים ב-overlay מוגדרים באותו קובץ/companion, המוסמכים המותאמים (`MainActivity.*`, `RemoteControlConsentActivity.*`, `RemoteControlService.*`, `UpdateInstallReceiver.EXTRA_INSTALL_KIND`, `AppLockGateActivity.EXTRA_PACKAGE`, `KioskEdgeOverlay.EXTRA_DRAWER_VISIBLE` בענף) מוגדרים, והשאר קבועי Android (`PackageInstaller`, `BluetoothDevice`, `BatteryManager`, `Settings`, `KeyChain`, `Intent`, `DevicePolicyManager`).
- תיקון קריסות #75/#76 (OutOfMemory ב-DNS): שורש — `DnsBlocklistStore.read` בנה `lines.toSet()` ואז עותק HashSet מנורמל שני, `loadEnabled` החזיק את כל הקטגוריות יחד, `BlocklistIndex` בנה מפה ממוזגת נוספת כשהאינדקס הישן עדיין חי, ו-`save` בנה מחרוזת ענקית אחת (`joinToString` + מיון). עכשיו: טעינה זורמת (`streamEnabled`/`forEachDomain`) ישירות ל-`BlocklistIndex.Builder` במפה אחת, שמירה זורמת שורה-שורה, תקרה 600K דומיינים לקטגוריה, ותפיסת `OutOfMemoryError` ברענון רקע וב-worker — האינדקס/הרשימה הקודמים נשארים, בלי קריסה.
- אימות #73 (סיסמה ריקה): כבר מתוקן — `PasswordManager.verify` מחזיר false על ריק בלי ניסיון כושל, `matches` תופס `InvalidKeySpecException`, ו-`PasswordModal.submit` חוסם ריק עם הודעה בעברית.
- אימות #20 (`removeActiveAdmin` SecurityException): כבר מתוקן — בדיקת `activeManulAdminComponent` לפני, try/catch SecurityException עם לוג, ורענון מצב ב-finally.
- תיקון #7 (BOOT_COMPLETED): `ScheduleBoundaryReceiver.onReceive` עטוף כולו ב-try/catch Throwable, cast בטוח, בדיקת user-unlocked בטוחה, `pending.finish()` ו-`recordLog` ב-runCatching — כשל בבוט נרשם ולא מפיל תהליך; לוחות מתחמשים מחדש בטריגר הבא.
- תיקון 9 שגיאות PR #74: `setSdpObserver` הועבר מתוך `RemoteInputEvent` (שם קרא ל-`fail` לא מוגדר) לתוך `RemoteControlPeer` ליד `createSdpObserver`; `RemoteControlAccessibilityService.inject` הפך ל-`internal` כדי לא לחשוף את `RemoteInputEvent` הפנימי; `NfcSunVerifier.postVerify` קיבל `return try` (חסר return); ב-`NetFreeCertificateManager` כל `withContext` בוליאני טופס במפורש `withContext<Boolean>` (התקנה/הסרה/אימות) נגד הסקת `Any`. סריקת דומים: אין עוד חשיפת טיפוס internal מפונקציה ציבורית בקבצי RemoteControl, ואין `&& withContext` נוסף.

## App lock (נעילת אפליקציות)

App-lock card in App & Content Management settings:
selected apps open only with a separate app-lock password (independent
of master/kiosk, same PBKDF2 + attempt lockout) or a verified NFC tap
(NTAG 424 DNA SUN, scope `app_lock`, fail-closed until the verifier
server exists). Unlock lasts 5 minutes per app; "relock everything now"
clears sessions. Fully reversible: master switch off releases all apps
immediately and keeps the selection; removing the password turns the
lock off; enabling requires a password first so there is always a way in.

Enforcement: `AppLockAccessibilityService` (window-state events only, no
polling) raises `AppLockGateActivity`; cancel goes home.

Manifest entries are now in this overlay: `app/src/main/AndroidManifest.xml`
(branch manifest + app lock, NFC permission/feature, remote control and
FCM entries) and `res/values/app_lock_strings.xml`
(`app_lock_accessibility_label` / `app_lock_accessibility_description`,
the missing string that broke the build). See `APP_LOCK.md`.

## רשימת אבטחה/שחזור (לא מוחל, לא נדחף)

- פקיעת הרשאת מנהל 30 יום: מיגרציה `015_manager_expiry_security_perf.sql`
  (לא מוחלת; דורשת אישור בעלים ובדיקת `pg_get_functiondef` לפני החלה,
  ומניחה 007–014 לפי הסדר) + תצוגת פקיעה וחסימת שימוש במנהל שפג באפליקציה,
  עם נפילה בטוחה אם `expires_at` עוד לא קיים בשרת. ביטול/פקיעה מבטלים
  פקודות ממתינות (015 מחזיר את ביטול הפקודות ש־012 דרס מ־007).
- מייל מנהל: ניסיון חוזר לשליחת `notify-manager-request` לאותה בקשה בלי
  כפילות; Resend/דומיין/בדיקה אמיתית מתועדים ב־`docs/SUPABASE_SECURITY_PERF_HE.md`.
- Supabase: הקשחת SECURITY DEFINER, RLS סגור ל־root_admins/audit,
  אינדקסי FK וביצועי RLS במיגרציה 015; הגנת סיסמאות דלפו היא הגדרת
  דשבורד Auth מתועדת במסמך, לא קוד.
- שחזור מלא לפני ביטול ניהול: `FullRestore.kt` + `FullRestoreSection`
  תמיד בהגדרות ובמסך ההתקנה, אחרי אישור וסיסמת מנהל אם קיימת — כיבוי
  אוטומציה (לוחות זמנים/פריסטים/מכסות/אזורי מיקום/remote_block, ההגדרות
  נשמרות כבויות) ראשון, AppStop לפני ניקוי רשימות שומרי מידע־אפליקציה,
  שומרים/VPN/לאונצ'ר עם אימות עצירת שירותים, אפליקציות מוסתרות/מושעות
  וחסימות הסרה בבעלות, מושבתות רק לפי ספר, הגבלות מהספר הידני ומקורות
  מנעול, רדיו/סיבוב (כולל user_rotation) עם snapshot שנמחק רק אחרי
  אימות, תעודות NetFree אחת־אחת בבעלות (בלי בעלות: דיווח ידני + כפתור),
  ביטול הרשאות עצמיות (`revokeSelfPermissionsOnKill` ב־API 31+, אחרת
  DPM denied לבעלות) והרשאות מיוחדות בדיווח כנה עם כפתורי מסכי מערכת.
  סיסמאות ונתונים לא נמחקים. סריקת חבילות כושלת = כשל קריטי בכל שלב;
  Profile Owner חוסם ביטול (אין API לשחרור, הסרת פרופיל בהגדרות);
  אימות סופי מלא (חריגה = בעיה) וביטול עם אימות חוזר לפני/אחרי ודיווח
  מדורג (הצלחה רק כשאומת, בקשה לא מאומתת = חלקי + בדיקה חוזרת).
  `onFinished`/הגנה עצמית רק אחרי שחזור נקי/ביטול מאומת; הפרדת רענון
  מצב מהגנה עצמית במסכים הקוראים תדרוש שינוי ב־MainActivity (לא בוצע).
  לא אומת על מכשיר.

- Manifest: `tools:replace="android:icon"` on `<application>` so the
  Manul icon wins over a library manifest icon during manifest merging.
  Duplicate scan: no duplicate permissions, features, activities,
  services, receivers or providers.
- תיקון `setExactAndAllowWhileIdle` / `KEYGUARD_SERVICE` unresolved: שני הסמלים אינם קיימים ב-`FullRestore.kt` או ב-`NetFreeCertificateManager.kt` המקומיים (ה-SHA של FullRestore בענף זהה למקומי), ו-`KEYGUARD_SERVICE` אינו מופיע בשום קובץ ב-overlay. האתר היחיד של `setExactAndAllowWhileIdle` הוא `ScheduleBoundaryReceiver` על `AlarmManager` תקין; נוסף שם fallback ל-`setAndAllowWhileIdle` אם הרשאת אזעקה מדויקת נשללה בין הבדיקה לקריאה (SecurityException). סריקת דומים: כל קבועי `*_SERVICE` הלא-מוסמכים ב-overlay הוסמכו ל-`Context.*` (ManulApplication, MainActivity, SupabaseRemoteManagementService + import Context), ואין עוד `getSystemService(<CONST>_SERVICE)` לא מוסמך. אם הלוג המדויק מצביע על קובץ/שורה אחרים, צריך את שורת השגיאה המדויקת.
- תיקון `CallScreeningService` unresolved (`EXTRA_FORCE_ANSWER` /
  `ANSWER_TEXT` / `TIMEOUT_MS`): שלושת הקבועים הוגדרו top-level בכל
  החבילות ב-overlay — `com.manul.lock` (ה-`EXTRA_FORCE_ANSWER` הקיים
  ב-`QrGateUi.kt` + `ANSWER_TEXT`/`TIMEOUT_MS` ב-
  `ManulCallScreeningConstants.kt` חדש), `com.manul.lock.launcher`,
  `com.manul.lock.security` ו-`com.manul.lock.security.nfc` (קובץ
  `ManulCallScreeningConstants.kt` בכל אחת, כולל object לגישה
  מוסמכת). ערכים זהים בכל מקום: `com.manul.lock.extra.FORCE_ANSWER`,
  `com.manul.lock.extra.ANSWER_TEXT`, `TIMEOUT_MS = 4_000L`. נוספו גם
  ל-`PasswordGate` ול-companion של `MainActivity`,
  `KioskQuickDrawerActivity` ו-`ManulHomeActivity`. סריקה: בדיוק
  הגדרת top-level אחת לכל קבוע בכל חבילה, בלי כפילויות; ה-
  `TIMEOUT_MS` הפרטי של `NfcSunVerifier` (10_000 Int) נשאר ומנצח
  בתוך המחלקה שלו. קובץ `ManulCallScreeningService` עצמו אינו
  ב-overlay (רק ב-Manifest/ענף) ולא נוצר כאן כדי לא לדרוס אותו.
- תיקון FullRestore/NetFree: הוסר `RestrictionSource.REMOTE_PROTECTION`
  הלא-קיים מרשימת מקורות ההשהיה (נשאר `REMOTE`; ה-
  `SettingRestrictionSource.REMOTE_PROTECTION` הקיים נשאר). ב-
  `NetFreeCertificateManager` הצלחת הסרה/התקנה נקבעת ע"י סריקת
  האימות מחדש, לא ע"י טיפוס ההחזרה של `uninstallCaCert`/
  `installCaCert` (Unit/Boolean).
- DnsFilterPolicyTest: נוספו `DnsFilterPolicy.isNetFreeAllowed`
  ו־`categoryBlocksDomain(domain, categories: Set<ContentCategory>,
  allowedDomains: Set<String> = emptySet())` — חתימה אחת בלבד בצורה זו,
  בלי overload עמום עם default. נשמר גם
  `categoryBlocksDomain(category, domain, rules = category.domains)`
  שהטסט בענף קורא לו; הטיפוסים שונים לגמרי ולכן אין עמימות.
  התאמת סיומת ופטור חיבוריות חיונית לפרסומות, כמו ב־evaluate.
- DnsFilterPolicyTest (safeSearch/explicitBlacklist/allSeven):
  שלושתם נופלים כי ה-Proxy בטסט מממש רק
  getBoolean/getString/getStringSet וזורק על getAll, ו-
  `DnsFilterPolicy.snapshot()` תלוי רק ב-`preferences.all`.
  נוסף fallback: אם getAll נכשל, קוראים את כל המפתחות הידועים
  (master/full/strict/safe_search, blacklist/whitelist/keywords,
  קטגוריות ורשימותיהן) ואת מפתחות ה-per-app של החבילות
  המוערכות דרך ה-getters הפרטניים. `evaluate(preferences, ...)`
  מעביר את packageNames ל-snapshot בשביל זה.
- Lint `InvalidFragmentVersionForActivityResult`: תלות טרנזיטיבית
  פתרה `androidx.fragment:fragment:1.2.5`, אבל
  `registerForActivityResult` / `rememberLauncherForActivityResult`
  דורשים fragment ‏>= 1.3.0. נוספה תלות מפורשת
  `androidx.fragment:fragment:1.8.5` ב־`app/build.gradle.kts`
  (מיושרת עם activity 1.10 / lifecycle 2.8.7) שמשדרגת את
  הטרנזיטיבית הישנה. סריקת דומים: 19 אתרי שימוש ב־12 קבצים
  (18 `rememberLauncherForActivityResult` + ‏1
  `registerForActivityResult` ב־`RemoteControlConsentActivity`) —
  כולם מאותה סיבה וכולם מכוסים בתיקון התלות האחד; אין שימוש
  ישיר ב־Fragment/FragmentActivity באפליקציה (כל ה־activities
  הם ComponentActivity), ואין קובץ lint/baseline שמדכא את הבדיקה.
  לא נבנה מקומית — בניית ה־PR (כולל lint) תהיה האימות הראשון,
  וצריך לוודא שם שה־fragment הנפתר אכן 1.8.5.

- Device fixes: AppLock whole page scrolls; category sub-screen Back no longer loops; launcher/kiosk activation requires master password, existing no-password mode exits free.

- Home default without Device Owner: enabling a launcher opens the system ROLE_HOME dialog (Android 10+) or Home settings (older); Manul cannot silently become Home without Device Owner, where addPersistentPreferredActivity does it silently. Fixed activate() to open the launcher when Manul is already default and to launch the role dialog from the Activity without NEW_TASK.
- תיקון הרשאת מסך בית (2026-12-19): פעילות ה-HOME הייתה מושבתת כשאין מצב פעיל, ולכן מנעול לא הופיעה בהגדרות מסך הבית של Android ולא הייתה זכאית ל-ROLE_HOME — הפעלת קונסולה תמיד נדחתה/הוחזרה וההגדרה לא נמצאה. עכשיו הפעילות תמיד מופעלת (מניפסט + reconcile), הבקשה נשלחת ב-startActivityForResult מהמסך הקדמי (`ManulHomeLauncher.requestHomeRole`), במסך לאונצ'ר ומצבי קיוסק יש כרטיס "מסך בית (לאונצ'ר)" עם סטטוס וכפתור בחירה, סירוב מציג דיאלוג עם כפתור אישור ומיקום ההגדרה (לא רק טוסט), ובמרכז ההרשאות השורה נקראת "מסך בית (לאונצ'ר/קונסולה)" עם סטטוס ברירת-מחדל אמיתי. כיבוי מצב מתוך הגדרות לא זורק החוצה; אם מנעול נשארת מסך בית בלי מצב פעיל מוצג מסך כבוי עם כפתורי הגדרות/בחירת בית אחר (בלי לולאה). הקונסולה אכן דורשת את התפקיד כדי שכפתור הבית יחזור אליה; בלי בעלות מכשיר Android דורש אישור ידני. לא נבנה ולא נבדק במכשיר.

- Update center fixes: LauncherAppIcon state is keyed by package
  (produceState kept the previous app's icon in a reused slot, so icons
  were sometimes wrong); same fix for the DNS per-app icon. Scan counts
  now match the pending ring (ignored updates reported separately, not
  counted as pending — the 14 vs 15 mismatch), and a failed/partial scan
  no longer reads as "no updates". Prebuild channel with no prerelease
  falls back to latest stable instead of failing with "No release is
  available for this channel"; non-version release tags are skipped.

- DNS/VPN back fix: all three back paths from dns_filtering (on-screen
  button, system BackHandler, controller/Escape preview key) now go
  through backToCategory(). Previously system back skipped the category
  to categoryReturnScreen, the preview key went home, and the on-screen
  button went to "category" — which renders blank when selectedCategory
  is null, looking stuck. backToCategory() falls back to
  categoryReturnScreen/home when no category is selected; applied to
  every category sub-screen (remote, app lock, NFC, stage five,
  uninstall picker, browser, FRP, watermark).

- AliExpress login / slow VPN fix: per-flow packet actors process TCP
  segments and UDP datagrams strictly in arrival order (per-segment
  coroutines on Dispatchers.IO reordered them: out-of-order buffering,
  duplicate ACKs, retransmits, stalls, login failures). SYN-ACK now
  offers MSS 1440 + window scale 4 and the client's scaled window is
  honoured (was capped at 64KB). No-SNI/ECH connections connect
  immediately instead of waiting the 350ms SNI timer. QUIC/DoT/blocked
  UDP is refused with ICMP port-unreachable (new codec builder) so apps
  fall back to TCP at once instead of waiting out QUIC timeouts.
  Connect timeout 10s -> 5s, pump buffer 64KB, unacked cap 1024.
  Essential-connectivity exemption (ads/trackers category only) now
  covers AliExpress/Alibaba/Alipay/Taobao/Tmall/Umeng and Google/Facebook
  sign-in domains that HaGeZi pro.mini lists as trackers and that broke
  account login. DNS forwarding remembers the last resolver that
  answered and tries it first (a dead first resolver cost 700ms on
  every uncached query). Not built — PR build, then device test:
  AliExpress login + browsing speed with full-traffic filtering on.

- Launcher is a separate home/settings category with all launcher/kiosk settings inside it. Passwords are a separate category at the top beside Settings (top lock + gear icons and cards), with back returning to the entry screen. Updates Center header also has a Settings gear beside back/title.

- App-lock master override + remote deletion: the master (admin)
  password always opens the app-lock gate (verifyAppLockOrMaster),
  including when the separate password was forgotten or is in attempt
  lockout; a correct secret never counts as a failure on the other
  credential, and master lockout still blocks master guessing.
  Changing/deleting the separate password on device now requires the
  master password (or the current separate password) instead of no
  verification. Remote control: app_lock_enabled joined the mirror
  catalog (enabling remotely requires an app-lock or master password
  on the device), the snapshot reports app_lock_password_set
  (existence only), and the manager screen stages
  app_lock_password_delete in the draft; on Save the managed device
  deletes the separate password and turns app lock off (selection
  kept), with read-back checks before ACK. No secret is transmitted.
  Not built — PR build, then device tests: gate with master password,
  delete forgotten password with master, remote delete from manager.

- Hotspot + VPN fix: turning the VPN on could kill hotspot clients'
  internet. The physical underlay is now declared on the Builder
  before establish() (was only set after), and underlay selection
  excludes tethering-downstream interfaces (ap/softap/swlan/rndis/usb/
  bt-pan/ncm) and restricted carrier networks, requiring
  NET_CAPABILITY_NOT_RESTRICTED; the cellular->Wi-Fi preference has the
  same guard, since a hotspot downstream also looks like validated
  Wi-Fi. Declaring the hotspot as underlay loops hotspot upstream =
  VPN / VPN underlay = hotspot. Note: Android does not route tethered
  clients through a VpnService, so hotspot devices keep internet but
  are not filtered by Manul; and the separate "block hotspot settings
  off NetFree" toggle still blocks the hotspot by design when on.
  Not built — PR build, then device test: hotspot on + client
  connected, turn VPN on/off, client keeps internet both ways.

- Hotspot filtering option ("סינון נקודה חמה בחסימות הרגילות",
  PREF_FILTER_HOTSPOT, default off): Android never routes tethered
  client traffic through a VpnService — Device Owner included, no API
  exists — and an unprivileged app cannot bind port 53 to answer client
  DNS, so the fallback is a filtering HTTP proxy
  (HotspotFilterProxyService, port 18080, foreground specialUse only
  while the toggle is on). A connected device configured with a manual
  Wi-Fi proxy (phone hotspot address shown on the DNS screen + 18080)
  gets the regular blocks evaluated by the same DnsFilterPolicy:
  enabled categories from the downloaded lists, personal
  blacklist/whitelist, keywords, Strict NetFree (60s-cached verdict,
  unknown never blocks). The toggle is its own opt-in (master forced on
  for the proxy copy). Clients restricted to private addresses, and to
  the tethering-downstream subnet when a hotspot interface is present,
  so it is never an open relay. CONNECT and plain HTTP supported;
  blocked hosts get a Hebrew 403 page. Limits, stated on screen: apps
  on the client that ignore the system proxy, direct-IP and QUIC/UDP
  bypass it. Toggle off stops the service (full reversibility);
  FullRestore clears the pref and stops it; remote mirror entry
  dns_filter_hotspot (restartVpn syncs the proxy). Not built — PR
  build, then device test: hotspot on, client proxy set to the shown
  address:18080, blocked category site refused, allowed site loads,
  toggle off stops filtering.

Floating-menu radio tiles are separate (console + multi-app kiosk):
the Wi-Fi tile opens only Manul's Wi-Fi popup and the Bluetooth tile
only Manul's Bluetooth popup (each keeps its own on/off switch).
Everything stays inside those launcher popups: no Android Wi-Fi
panel and no Bluetooth Settings are opened. Bluetooth connect,
disconnect and unpair are attempted inside the popup and report
honestly if Android denies them without system privileges.
Not built — PR build, then device test both tiles.

Floating-menu tiles now toggle directly in the popup shade (supersedes
the paragraph above): tapping Wi-Fi, Bluetooth, cellular (mobile
data), hotspot (new catalog icon "נקודה חמה", opt-in like the rest),
location (Device/Profile Owner via setLocationEnabled), Do Not
Disturb or flashlight switches it on/off in place, shade stays open
and state refreshes live. Wi-Fi/Bluetooth keep a small secondary
"רשתות ›" / "מכשירים ›" link opening only their own Manul radio
popup; Bluetooth without permission opens its popup for the
permission request. Brightness/volume sliders and media stay in the
shade. Android Settings never opens from the shade; denied toggles
(hotspot hidden API, Wi-Fi/Bluetooth on newer Android, location
without ownership) report honestly in a toast. Not built — PR build,
then device test every tile on/off in console + multi-app kiosk.

Hotspot tile fix: starting an AP is asynchronous, but the tile read the
state back immediately and reported accepted requests as "Android
denied toggling the hotspot from here", and the shade never listened
for the AP-state broadcast. HotspotToggle now tries the API 36
TetheringManager (reflectively), the hidden WifiManager call, and the
legacy wifi_ap_on global setting when WRITE_SECURE_SETTINGS is held;
retries once with station Wi-Fi off on radios that cannot do both
(restoring Wi-Fi on failure); polls the real AP state for up to 8s
before reporting failure; and reports DISALLOW_CONFIG_TETHERING
(Manul's hotspot guard / lock-hotspot-settings) as its own message
instead of a generic denial — that protection is never bypassed. The
tile shows "מפעיל…" while working and refreshes on the AP broadcast.
Not built — PR build, then device test hotspot on/off from console +
floating shade, with Wi-Fi on, and with the hotspot guard on.

Floating-menu catalog gained four more opt-in icons (off by default,
chosen in kiosk settings / time management like the rest, never
permanent): airplane mode, auto-rotate, battery saver (all tap =
on/off in the popup, verified by read-back, honest toast when Android
denies — airplane/battery-saver have no public API, rotation needs
write-settings permission) and screenshot (action tile: closes the
shade, captures via AppLockAccessibilityService global action, honest
message when that service is off). Hotspot was already in the catalog.
Not built — PR build, then device test each new tile.

NFC password organized into password settings: the separate NFC card in
the protection category and the `nfc_unlock` screen are gone; the full
NFC flow (status: hardware/on-off/server, tap-to-verify, active-session
countdown + end-now) is now a section inside PasswordSettings, right
after the QR issue section, visible only after admin authorization.
The section explains the tag unlocks instead of the master password
(password settings, kiosk exit, app lock; consumed immediately at each
gate), and the tap button is disabled with a clear message until a
master password exists. Removing the master password now also clears
any active NFC session (like QR revocation). Passwords card subtitles
(home + settings) now say admin/kiosk/QR/NFC. Gates unchanged:
GateAlternatives in password-settings verify, kiosk floating menu, and
app lock; still NTAG 424 DNA SUN + server only, fail-closed until the
verifier server is configured. Not built — PR build, then device test:
passwords screen shows QR then NFC, no NFC card in protection category.

Launcher search only finds approved/assigned apps: the console search
drawer no longer bypasses assignment -- in both console implementations
(StageNineScreens console/drawer and ManulHomeScreen ConsoleHome) search
uses the same set as the console row: assigned to the current All/Games
menu (never "none"), and pinned when a pinned/home selection exists.
Multi-app kiosk search already filtered to approved apps + web tiles;
single-app kiosk has no search. Settings pickers (assignment, single-app
and multi-app selection) still list all apps, since that is where apps
are approved. Not built -- PR build, then device test: assign an app
"none" / to Games, search it from All and from the drawer, it must not
appear; approved app in the current menu is found.


NFC/QR permissions audit: NFC permission + optional NFC feature are in
the manifest; QR uses ZXing (encode/decode), system camera preview and
image picker, so no camera runtime permission is required for QR itself
(CAMERA permission remains for flashlight; camera feature is now
required=false). Camera/image-picker launch failures now show an honest
message instead of crashing when no handler app exists. NFC code is
complete on-device (reader mode, SUN parser, HTTPS verifier client,
session consume) but still fail-closed until MANUL_NFC_SUN_VERIFY_URL
points to a deployed verifier and a provisioned NTAG 424 DNA tag is
enrolled server-side. Not built/device tested.

## NFC server + remote audit (local, not deployed)
- Added locally, NOT applied/deployed (owner approval required): migration
  `016_nfc_tags.sql` (service-role-only `nfc_tags`/`nfc_audit`, atomic
  counter burn), Edge Functions `nfc-sun-verify` (JWT + device ownership/
  approved admin, PICC AES-CBC decrypt, AN12196 SV2 session CMAC with
  empty MAC input, odd-byte truncation, replay burn, 5-minute grant) and
  `nfc-tag-admin` (Root Admin register/revoke; per-tag file-read key stored
  AES-GCM-encrypted under `NFC_MASTER_KEY_HEX`). Secrets needed:
  `NFC_META_READ_KEY_HEX`, `NFC_MASTER_KEY_HEX`. Client now sends the
  signed-in Supabase JWT + publishable apikey. AES/CMAC/PICC test vectors
  verified locally in Node. Still needs: apply 016, deploy both functions,
  set secrets + `MANUL_NFC_SUN_VERIFY_URL`, provision a real NTAG 424 DNA
  (SDM MAC input offset == MAC offset, enc off), register it, device test.
- Remote audit: settings mirror, draft/save/send, ACK/failure, 48h queue,
  chat, pairing/Root Admin/expiry, app-lock password delete and push-wakeup
  code exist. Not complete end-to-end: google-services Gradle plugin still
  not enabled (no FCM token), `notify-remote-sync` deploy/secrets/webhooks
  unverified, manager email/Resend unverified, no two-device test.

- שליטה מרחוק/NFC: פלאגין google-services הופעל, נוספה פונקציית מייל `notify-manager-request`; סדר פריסה מלא ב־`docs/REMOTE_NFC_SETUP_HE.md` (מיגרציות/סודות/webhooks דורשים אישור, לא בוצעו).

- NFC ordinary cards: Rav-Kav/payment/any card can be registered by card ID in password settings (only after master verification + explicit cloneability warning) and then unlocks at all NFC gates (password settings, kiosk, app lock) like the master password. Only a SHA-256 hash of the UID is stored; cards can be removed individually and are cleared when the master password is removed. Secure NTAG 424 DNA SUN remains the strong option. Some payment cards randomize UID per tap and will not work.

- System Private DNS (DoT) in the VPN/DNS screen: add a hostname (or pick
  a preset) and activate it as Device Owner/system manager via
  `setGlobalPrivateDnsModeSpecifiedHost`, with read-back verification and
  honest errors (invalid host, host not serving DoT, no Device Owner).
  Previous mode/host is snapshotted once; turning off restores it exactly
  (original OFF becomes opportunistic — Android gives a Device Owner no
  OFF setter — and the UI says so). FullRestore restores it too.

- נגישות שמתכבה פתאום: בדיקת הסטטוס כבר לא נחסמת על ידי דגל ACCESSIBILITY_ENABLED הכללי (יצרנים משאירים/מאפסים אותו בעדכון) — רשימת AccessibilityManager ורשימת השירותים המופעלים הן הקובעות. שירות שנראה מופעל לפני עדכון האפליקציה האחרון ונעלם אחריו משוחזר אוטומטית אם למנעול יש WRITE_SECURE_SETTINGS (הרשאת פיתוח, מוענקת ב-ADB/הקמה בלבד; נוספה ל-Manifest), תוך שמירת שאר השירותים ואימות קריאה־חזרה; כיבוי מכוון אחרי העדכון לא משוחזר. בלי ההרשאה שום אפליקציה לא יכולה להדליק נגישות בעצמה — מסך ההרשאות מסביר זאת, מפנה להגדרות Android, ומציע רענון סטטוס (גם מתרענן ב-ON_RESUME).

- Full-traffic engine speed (default split-tunnel unchanged): flow keys without per-packet address strings, no redundant IO dispatch per packet/datagram, 256KB socket buffers, delayed ACK (one per two segments), one mutex hold per window-fitting download burst; full-mode builder sets metered=false and excludes LAN/private routes on API 33+.

- ביקורת כל הלחצנים/הרשאות/חסימות (2026-12-19): נספרו 102 מתגים לוגיים במסך הראשי, 51 קבועים בהגנות/DNS, 93 מופעים בלאונצ'ר/זמנים, 39 הגדרות מראה מרחוק, 42 חריגים באזור סיסמאות/מרחוק/שחזור. תוקנו מקומית: כיבוי תמיד מותר בלי בעלות/נגישות, מצב מוצג מול אכיפה אמיתית, snapshot/commit מאומת ו-rollback, VPN/hotspot מצב אמיתי וסגירת חיבורים, קיוסק PIN/אוטומציה בלי מעקף סיסמת מנהל, lock-task מאומת, NFC רגיל רק רמת קיוסק (לא מנהל — מתקן את הקטע למעלה), AppLock Back/relock, QR/NFC צריכה וביטול מאומתים, מראה/פקודות מרחוק אכיפה וולידציה, אישור הסרת אפליקציה. ניקוי מלא תמיד בהגדרות (אישור → סיסמת מנהל אם קיימת → דוח): אוטומציה/לוחות/מכסות/אזורים כבויים ראשונים, כל החסימות/מדיניות/לאונצ'ר/VPN/תעודות NetFree/הרשאות עצמיות מנוקים או מדווחים כידניים כש-Android לא מאפשר הסרה עצמית; סיסמאות ונתונים לא נמחקים. לא נבנה ולא אומת במכשיר — בניית PR ובדיקת מכשיר (עם ובלי Device Owner, שני מכשירים למרחוק) עדיין נדרשות, וסמלים המוגדרים מחוץ לעץ המקומי יאומתו רק בבנייה.

- חסימת כניסה להגדרות סיסמאות: המתג לשעבר "שינוי סיסמת מסך נעילה (לא זמין)" חוסם כעת כניסה להגדרות הסיסמאות של מנעול — כל כניסה דורשת סיסמת מנהל מחדש גם בתוך מושב פתוח, הפעלה/כיבוי דורשים סיסמת מנהל, אי אפשר להפעיל בלי סיסמת מנהל, מחיקת סיסמת מנהל ושחזור מלא מכבים את החסימה. המתג מופיע רק בתפריט הסיסמאות למעלה בהגדרות, לא ברשימת ההגנות הרגילה. לא נבנה/לא נבדק במכשיר.

- Battery minimization (local, not pushed/built): no wakelock existed and
  none was added; VPN/Supabase background work stays event/push-driven.
  Remote-management screen polling (8s refresh, 2.5s ACK) now pauses
  unless the screen is STARTED, and ACK polling stops after ~2 minutes
  (48h queue keeps the change). All Compose Flow collection is
  lifecycle-aware, so Room/status flows stop in background. AppLock
  accessibility caches enabled/locked/IME packages via a preference
  listener instead of decrypting/copying sets and listing IMEs per
  window event. VPN network callbacks ignore capability changes that
  cannot affect underlay choice (signal/bandwidth). Full-traffic parse
  skips unused checksum verification and allocates TCP options only on
  SYN; owner-package IPC is skipped when no per-app rules exist;
  hasPerAppRules is computed once per snapshot; DNS forwarding reuses a
  ThreadLocal 64KB buffer and normalizeDomain has an allocation-free
  fast path. Hotspot proxy reloads are debounced/coalesced, stale
  generations skip disk work, index rebuilds only for category/list
  changes, relay flushes at burst end, and tethering-interface lookup
  is cached 30s on the accept path. Supabase HTTPS keeps connections
  alive after fully-read bodies instead of TCP+TLS per request.
  Remote-control watchdog sleeps to the nearest deadline (capped 15s)
  and its notification countdown is system chronometer, not periodic
  notify(). Nightly DNS-list WorkManager gets a 6h flex window plus
  battery/storage-not-low constraints. Default VPN mode and all
  visuals unchanged. Not built/device-measured: PR build, then device
  battery measurement (idle overnight, VPN on/off, full-traffic
  download, remote screen backgrounded) is still required; three
  accessibility services and their XML are outside this local tree and
  were not audited here.

- Battery minimization (VPN default unchanged): Device Owner paths stay event-driven (FCM wake-up, no background polling; remote screen refresh only while visible, now every 20s; ACK checks bounded and visible-only), schedules use one next-boundary exact alarm (inexact fallback without permission), DNS lists refresh nightly in a 6-hour flex window with battery/storage/network constraints and exponential backoff, and accessibility services are package-scoped where possible with notificationTimeout 100–200ms instead of 0 to coalesce UI event bursts. No wake locks added. Not built/device measured yet.
  Follow-up from the same audit: nightly DNS-list downloads now run
  only when filtering is wanted and only for enabled categories (manual
  refresh forces all), use ETag/304 to skip unchanged lists, and stop
  retrying after 3 attempts. Remote-control accessibility requests zero
  events at runtime (touch injection only). AppLock returns before any
  preference/IME read when disabled. Accessibility enabled-timestamp
  writes are throttled to stale/pre-update values. Geofence transitions
  run one automation refresh (not two), empty-zone removal is skipped
  when already empty, and the registration signature is geometry-only
  so package/hour edits do not re-register geofences.

- Root Admin access choice + mandatory custom registration name (local only,
  not pushed/built/applied): managed-device registration now asks an explicit
  yes/no — "כן, לתת גישה" / "לא, בלי גישה" — with no preselected answer;
  registration stays disabled until a choice is made. Yes keeps Root Admin
  visibility/approval of manager requests; no means the Root Admin cannot
  see/decide them, gets no manager-request email, has no root pairing bypass
  and no NFC tag-admin authority for that device — pairing is approved only
  on the managed device itself, with no Root Admin pre-approval. Enforced in
  migration `017_root_admin_access_choice.sql` (RLS, pairing gate, decide/
  expire RPCs) plus `notify-manager-request` and `nfc-tag-admin` Edge
  Functions; existing devices default to no access until the owner chooses.
  Registration names are mandatory and must be chosen by the person: account
  creation, device registration, manager request and pairing all reject a
  blank name and the phone's own model/device/Settings name (never prefilled
  from `Build.MODEL`); the background service refuses to register until a
  custom name and the yes/no choice exist. Migration 017 must be applied
  (owner approval) before/with the release — registration fails closed
  without it instead of silently ignoring the choice. Not built or
  device/server verified yet.

- Manager cancellation from the managed phone requires the master password
  (local only, not pushed/built): revoking an approved manager, approving a
  new pairing, updating registration while a manager is paired (including
  opting out of Root Admin access, which disconnects a paired Root Admin),
  leaving the managed role, and signing out on a managed device all ask for
  a fresh master-password verification on that phone; the settings-entry
  unlock is not reused. The actions fail closed while the approved-manager
  list has not loaded and when no master password is set at all. Remote
  unlink commands remain unsupported. Not built or device-verified yet.

- Location-permission setup now enters Location settings (local only, not
  pushed/built): approving precise location from the "הגדרת הרשאה" button in
  the location-zones section opens the app's Location permission page
  (deep link, falling back to app details, same task) for step 2
  "Allow all the time", instead of only showing "אזורי המיקום עודכנו.".
  The same applies when fine location is already granted, when it is
  permanently denied (dialog will not show again), and when the in-app
  background-location request is denied (Android 11+ grants it only in
  Settings). Returning from Settings re-checks fine+background location
  and registers enabled zones, or says honestly that background location
  is still missing. The zone switch keeps its in-place flow. Not built or
  device-verified yet: PR build, then device check of the approve →
  Location settings → "Allow all the time" → return flow.

- כל הרשאות והגדרות החובה מרוכזות במסך אחד בהגדרות; תפריטים אחרים רק מפנים אליו.

- Daily-quota clock fixed locally (not pushed/built): the analog picker
  was composed inside the weekly-schedule section, so with that section
  collapsed tapping the quota duration field opened nothing. The picker
  now lives in the quotas section and opens immediately for duration,
  start and end. Quotas gained an optional enforcement window
  ("המכסה נאכפת רק בשעות מסוימות", start/end on the clock, overnight
  supported, DB v9 migration 8→9, existing quotas stay all-day):
  outside the window the quota does not block, and the next window
  boundary wakes automation. Device check still required.

- Daily quota is duration-only locally: 1, 1.5 (default), 2, or 3 hours; no start/end window.

- Home top-left as in 1.3.2: red lock icon (passwords) beside the settings gear, then info. Bottom Settings card above Favorites/Updates holds management only; appearance/language moved into the passwords menu and also remain in the top gear menu. Nothing deleted.

- Favorites card on home immediately above Updates center (local only, not pushed/built).

- Remote management old command list removed locally (not pushed/built):
  Wi-Fi/Bluetooth settings restrictions are switches in Device protections
  (with 15-minute maintenance), Console/Kiosk/off are mode buttons in the
  launcher section, and pause/resume-all are in the schedules section
  beside per-schedule switches. All stage into the draft and use the
  existing device command handlers; two-device check still required.

- Permanent VPN/DNS whitelist: Supabase (`supabase.co`, `supabase.com`) and GitHub (`github.com`, `githubusercontent.com`, `githubassets.com`), including all subdomains, are checked before every block rule (categories, blacklist/keywords, per-app rules, fully blocked apps, Strict NetFree, strict QUIC refusal) and are never blocked.

- Home: bottom Settings card opens all management settings; top gear opens the small appearance/language menu (unchanged), top lock opens passwords with appearance/language below them.

- Remote-control audit vs regular settings (local only, not pushed/built):
  added remotely editable protections credentials, factory/network reset,
  auto-rotate, NFC, auto time/timezone (enable-only remotely), keyguard,
  third-party capture, incoming calls, watermark, app-stop block and
  app-info guards (disable/archive, force-stop/clear, open); mirror added
  launcher landscape/notch/shade gestures and safe floating-menu icons.
  Removed/blocked as harmful to remote control itself: wifi_lock and
  mobile_data rows removed from remote UI and remote enable rejected
  (turn-off still accepted as rescue), updates_disabled removed from the
  mirror catalog, and connectivity-killing floating icons (wifi, cellular,
  hotspot, airplane, battery saver, close app, power) plus Private DNS
  host are not mirrored. Still local-only by design: passwords/QR/NFC
  registration, permissions/roles, FRP accounts, Wi-Fi allowlist SSIDs,
  schedule/quota/geofence editing (per-schedule toggle exists), app
  install/uninstall. Two-device check still required.

- Location zones are search-first locally (not pushed/built): typing a
  city/place shows automatic suggestions from a 1,228-locality offline
  Israeli catalog (CBS locality data in assets/israel_localities.tsv) (Hebrew/English names and common aliases), with
  Android Geocoder as a fallback for streets and smaller places inside
  Israel. Choosing a result moves the zone, labels the selected place,
  and fills an empty zone name. The map is clearer (sea/land contrast,
  all catalog localities as dots, major-city labels, north marker,
  selected-place label and exact radius) and tapping it identifies the
  nearest catalog city when close. Device check still required,
  including Geocoder availability/network behavior on the phone.
- Location-zone precision (local only): search accepts a full street
  address with building number or an Israeli postal code; geocoder
  suggestions show the full address line and postal code for verification
  before selection. Radius can be typed exactly in meters or kilometers
  (100 m–50 km) or chosen from 100/200/500 m and 1/2/5 km presets, in
  addition to the slider. Device/geocoder check still required.
- Remote management entry moved (local only): it now lives only in the
  top-left menu (Info sheet button, still behind the remote-management
  gate) and was removed from the bottom Settings protection category,
  where app lock remains. Back from remote management returns home.
- Remote-management foreground notification now says the device is syncing
  with Manul (מנעול), not Supabase.
- Weekly automatic cache cleanup (local only, next update): a WorkManager
  job runs once a week while the device is idle and battery is not low,
  deleting Manul's own stale cache files (internal + external cache,
  e.g. downloaded update APKs) older than one day. Recent files are kept
  so an in-progress download/install is never disturbed. Toggle in
  Device health ("ניקוי מטמון אוטומטי שבועי", on by default); turning it
  off cancels the job. Android does not allow clearing other apps'
  caches, so only Manul's cache is cleaned. Not built/device-tested yet.
- NFC plain-card registration fix (local only, next update): a Rav-Kav /
  payment card that exposes an Ndef technology with an empty, unreadable
  or static (no-SUN) message no longer fails registration with "no
  readable NDEF"; the reader falls back to the card UID and registers it
  as an ordinary card (master verification + cloneability warning still
  required, kiosk/app-lock gates only, SHA-256 of UID only). The same
  fallback applies at gates, so a registered card opens there too. A URI
  carrying malformed SUN parameters is still rejected outright and never
  downgraded to UID. Not built/device-tested yet — verify on the phone
  with the same Rav-Kav and payment card that failed before.
- Remote management sections are collapsible locally (not pushed/built):
  every card and subsection starts collapsed, including notifications,
  managed-device details, approved administrators/requests, unlock request,
  chats, Root Admin approval, pairing, approved devices, draft changes,
  command status, device protections and their groups, all mirrored
  settings and their catalog subsections, pending unlock requests, mirrored
  device-state subsections, apps, and remote-control panels. Tapping a
  section header expands/collapses only that section; counts remain visible
  in collapsed titles. A pending/live remote-control session force-expands
  its panel so disconnect is never hidden. Device check still required.
- Finish-management approval and per-device chat locally (not
  pushed/built): a prominent finish button for the selected device asks
  for confirmation and sends the whole pending draft in one batch (or
  closes the device when nothing is pending). Switching devices is
  blocked while a draft/ACK is outstanding so changes cannot be silently
  discarded. The chat tab/title name the selected device, opening chat
  reloads and marks that device's messages read, switching devices while
  chat is open switches the conversation (and clears the unsent draft),
  and late chat responses cannot overwrite another device's conversation.
  Device check still required.
- Delete a specific managed device (local only, next update): every device
  in "Devices that approved you" now has its own red "מחיקת המכשיר" action.
  It opens a confirmation naming that exact device; confirming revokes only
  this manager's approved-admin link through the existing server RPC, which
  also cancels this manager's pending/processing commands and approved
  manager-access request for that device, then refreshes the list. If the
  deleted device was selected, its selection, unsaved draft and loaded
  panels are cleared. It does not erase the managed phone, delete the
  device record, or revoke other managers; managing it again requires new
  approval and pairing. Not pushed/built/device-tested yet.
- Automatic return to normal Home on kiosk exit (local only, next
  update): leaving any kiosk/console mode (floating-menu safe exit,
  turning the mode off in Settings, remote "off", or a scheduled
  window ending) now goes straight to the normal Home app with no
  question/chooser in between. Manul remembers the Home app that was
  default before it took over (`rememberNormalHome`, for every
  ownership level, not only Device Owner) and opens that launcher by
  explicit component (`stockHomeIntent(context)`), so it works even
  while Manul is still the default Home app without Device Owner.
  Pressing Home afterwards reaches ManulHomeActivity with no mode on
  and forwards to the same normal Home automatically; the mode-off
  screen with "choose another Home app" remains only as a fallback
  when the device has no other Home app. Not pushed/built/device-
  tested yet — verify exit from single/multi/console with and
  without Device Owner, then Home press.
- Cancelling Manul's uninstall block under the global block (local only,
  next update): turning off "מניעת הסרת מנעול" now really clears
  Manul's own per-package uninstall block even while the global
  "חסימת הסרת אפליקציות" (`DISALLOW_UNINSTALL_APPS`) restriction is
  active. Root cause: `isUninstallBlocked()` reports the effective
  state (true because of the global restriction), the old
  snapshot/restore captured that effective `true` and "restored" it on
  turn-off, and verification then failed — so the switch was trapped
  on. Now on = block, off = clear unconditionally, verification accepts
  the still-effective global block as a separate switch, legacy
  snapshots are dropped, and both status lines (Settings and the
  required-permissions center) say Manul's block is cancelled while
  the global block remains. The permissions-center switch now follows
  Manul's consent instead of the effective state and can always be
  turned off. The same fix applies to per-app uninstall-block switches
  (picker and app catalog). Not pushed/built/device-tested yet —
  verify: global block on + self-protection on, turn self-protection
  off (switch stays off, no error), then turn the global block off and
  confirm Manul's own block did not come back.
- Separate launcher settings profile (local only, next update):
  protections/guards changed while a launcher/kiosk mode is active are
  saved as launcher-only overrides (`stage9_profile_*`, see
  `LauncherSettingsProfile.kt`) and never overwrite the regular
  setting. Entering a mode applies the overrides; leaving every mode
  restores the regular settings. Covered: generic user-restriction
  protections (e.g. Block Autofill, Block Assist content sharing),
  preference-only protections/guards, and the status-bar shade
  (launcher switch applies only inside the mode; the regular guard
  governs outside). Protections with platform side effects (Wi-Fi,
  camera, capture, rotation, time, keyguard, backup, FRP, watermark,
  calls, microphone, NFC, app-stop) remain regular settings. Full
  restore clears the profile. Not pushed/built/device-tested yet —
  verify: enable Block Autofill inside console, exit (regular setting
  unchanged, autofill back), re-enter (blocked again); launcher shade
  switch on, exit (shade back), regular guard on outside (shade off
  in regular use).
- Resume same screen: leaving Manul mid-settings and returning lands on
  the exact same screen (screen/category/return targets are saveable, so
  even process death with the task in recents restores them). The admin
  session still ends on backgrounding: a locked screen returns behind a
  fresh master-password gate, and dismissing it falls back home. Closing
  the app (task removed) or auto-close UI starts fresh as before.
  Not pushed/built/device-tested yet.
- Private DNS lock fixed (local only, next update): "נעילת Private DNS"
  could never turn on because the code used the invented restriction
  key `no_config_private_dns`; Android's real key is
  `disallow_config_private_dns` (`DISALLOW_CONFIG_PRIVATE_DNS`, API 29,
  written as the exact literal to avoid NewApi lint at minSdk 26), so
  `addUserRestriction` rejected it and the toggle rolled back. Fixed in
  the local list, the remote protection map and the remote
  connectivity-rescue clear. Same sweep: airplane/VPN/system-errors/
  remove-work-profile now use their `UserManager` constants instead of
  hand-typed keys; `auto_rotate` and `lockscreen_notifications` had
  invented keys too (`no_rotate`, `no_lock_screen_notifications` — no
  such restrictions), so locally they are now plain protections driven
  by their existing special mechanisms (rotation setting / keyguard
  flags), and remotely they got dedicated branches mirroring the local
  toggles instead of the generic restriction map. Stale invalid keys
  are filtered out of every restriction source/ownership ledger in
  `SettingPolicyEnforcementManager` so an old entry cannot poison
  reconcile. Not pushed/built/device-tested yet — verify: Private DNS
  lock on (switch stays on, Android Settings Private DNS greyed out),
  off again; remote auto-rotate and lockscreen-notifications on/off.
- Default Private DNS in DNS settings (local only, next update): the
  Private DNS host field is now pre-filled with Manul's default,
  `family.cloudflare-dns.com` (Cloudflare Family, filtered — chosen
  because system Private DNS bypasses the local VPN filter), when no
  host was saved yet; a saved host always wins. Preset chips save
  their choice and wrap in a FlowRow instead of overflowing
  off-screen in one Row, with the bypass warning unchanged.
- DNS screen huge empty gap fixed (local only, next update): the
  per-app list used `heightIn(max = 560.dp)`, so the LazyColumn
  claimed the full 560dp even with zero/few apps after search
  filtering, leaving a huge blank area. Its height now follows the
  filtered app count (capped at 560dp for internal scrolling), an
  empty result shows "לא נמצאו אפליקציות" instead of blank space,
  and the Private DNS preset chips got vertical spacing so wrapped
  rows do not touch. Not pushed/built/device-tested yet — verify:
  search filtering to 0/1 apps shows no large gap, full list still
  scrolls inside its capped area.
- Private DNS default activation fixed (local only, next update):
  activation could not succeed. Root causes: (1) the default button
  only selected/saved the host and pointed at the switch, so pressing
  it looked like a failed activation — it now activates immediately
  ("הפעלת DNS ברירת המחדל של מנעול"); (2) Android's
  `setGlobalPrivateDnsModeSpecifiedHost` is `@WorkerThread`/blocking
  with a live connectivity check, but was called from the switch's UI
  callback — enable/restore now run on IO with a busy state; (3) that
  connectivity check runs in Manul's process through Manul's own VPN,
  where the anti-bypass category, strict DoH list, Strict NetFree
  and the strict port-853 block refused exactly the chosen host
  (`family.cloudflare-dns.com`) — the selected host is now exempt
  (exact host only) while an activation marker is fresh and while
  Private DNS is enabled, in `evaluate()`, the policy-snapshot
  refresh (now also triggered by `private_dns_` keys) and the
  full-traffic engine's 853 block, with one retry on
  HOST_NOT_SERVING; (4) without Device Owner activation dead-ended
  with an error — it now snapshots, copies the host, opens the system
  Private DNS settings page (fallbacks: wireless/settings) and
  confirms or discards on resume. FAILURE_SETTING now explains
  unaffiliated secondary users/profiles. Not pushed/built/
  device-tested yet — verify: default button activates with VPN
  filtering/Strict on (switch stays on, actual state shows the host),
  switch activation of a preset/custom host, turning off restores,
  and the no-Device-Owner manual flow (paste, save, return, switch
  on; return without saving leaves it off).
- Incoming-call blocking could not turn on (local only, next update):
  the call-screening role was requested with a plain startActivity +
  FLAG_ACTIVITY_NEW_TASK, which is not a valid RoleManager request, so
  the role was never granted and the switch always rolled back. New
  shared `requestCallScreeningRole()` launches for a result from the
  foreground Activity (same contract as the Home role), falls back to
  default-apps settings when the role is unavailable, and is used by
  both the protection switch and the permissions-center row. Enabling
  now records a pending request; returning from the system dialog
  settles it on resume — approved turns blocking on automatically,
  refused leaves it off with a clear message. Turning off clears any
  pending request. Not pushed/built/device-tested yet — verify:
  enable switch -> approve role -> switch on and incoming call
  blocked; refuse -> stays off with message; permissions-center row
  grants the role; turn off/on again.
- Call screening in permissions center + owner auto-grant (local only,
  next update): the call-screening row did nothing on the phone. The
  screening service component is now re-enabled before requesting the
  role (a disabled service does not qualify and never appears in
  default-apps settings — same root cause as the Home role), the
  request is launched through an ActivityResultLauncher from the
  permissions center (whole row clickable, not only "פתיחה"), the
  shared helper unwraps the Activity from a wrapped Compose context,
  and the default-apps fallback now tells the user to choose Manul
  under Caller ID & spam. When Manul is Device/Profile Owner, all
  declared dangerous runtime permissions are granted automatically
  via `setPermissionGrantState` on app startup and when the
  permissions center opens, with a counted note on screen. Honest
  limit: Android has no silent-grant API for special access
  (accessibility, overlay, usage, notification access, VPN consent,
  exact alarms, install-unknown-apps, battery exemption) or roles
  (Home, call screening), so those still need their system screens.
  Not pushed/built/device-tested yet — verify: permissions-center
  call-screening row opens the role dialog / default-apps with Manul
  listed; with Device Owner, location/notifications/camera etc. show
  granted without dialogs.
- Single-app kiosk floating menu overlay (local only, next update):
  the shade previously lived only inside Manul Home, so pulling it
  while the locked app was in front could leave/restart that app and
  the menu vanished. New `SingleKioskOverlayService` shows only a
  small top handle over the locked app; pulling it down (or tapping)
  adds the existing floating shade as a true overlay window, and
  closing/back/scrim removes only that window, revealing the same app
  exactly where it was — no Home launch, no relaunch, no close. The
  password gate and master/power choices render inline in overlay
  mode (no Activity dialog token), settings stop the overlay before
  opening, exit/mode-off/full-restore stop the service, and Manul
  Home resume no longer relaunches the locked app while its in-app
  shade is open. Requires display-over-apps permission; without it
  Manul Home says so explicitly. Not pushed/built/device-tested yet —
  verify in single-app kiosk with overlay permission: pull handle
  down over the app, use tiles, cancel/confirm password gate, close
  shade and confirm the same app screen/state remains; repeat with
  Device Owner Lock Task and without it.
- Factory-reset block stuck on after turn-off fixed (local only, next
  update): generic restriction rows now report the real Android state
  (`UserManager.hasUserRestriction`) instead of the manual ledger, so a
  restriction that stayed enforced is shown honestly as "switch off,
  still active from another source" with its turn-off action. Turning
  the manual switch off adopts ownership of an enforced restriction
  when no other Manul source wants it, so reconcile actually calls
  `clearUserRestriction` even for a legacy application from before the
  ownership ledger; the already-off turn-off action releases the
  restriction from every Manul source. A clear Android still reports
  (another administrator holds it) is logged instead of failing
  reconcile, and removal-only source changes are never rolled back —
  previously that rollback resurrected the manual source and trapped
  the switch on. Not pushed/built/device-tested yet — verify: factory
  reset block on, off (label "לא מופעל", Android reset options
  reachable again); repeat for another generic restriction.
- Factory-reset block and Accessibility reset guard are now one switch
  (local only, next update): "חסימת איפוס להגדרות יצרן" and
  "חסימת מסכי אפשרויות איפוס" write both preference keys together in
  regular settings, favorites, the launcher profile and remote
  management (both remote rows stage/preview together and the device
  snapshot reports one unified value). Enabling uses whichever layer
  is available — Device Owner restriction, Accessibility guard, or
  both — and fails only when neither is available, with a partial-
  layer warning otherwise. Turning either switch off clears both
  keys and every Manul restriction source. Legacy divergent keys
  align to the stronger "on" until the next toggle. Not
  pushed/built/device-tested yet — verify: enable from each switch
  and confirm the other follows, disable from each and confirm reset
  options are reachable, repeat in favorites, launcher mode and
  remote management, and with only Device Owner / only Accessibility.
- Password-free entry and updates, protected settings (local only, next
  update): entering Manul/home and checking or installing updates no
  longer ask for the master password. The Updates Center always opens
  immediately; a legacy fully-locked App Center value now reads as
  updates-only, and the password settings no longer offer full lock —
  only App Center management (Google account, ignored apps, block &
  uninstall) can stay behind the master-password unlock. Check/install
  from the top-left Info sheet are direct too, while update channel and
  disabling updates remain protected settings. Returning from the
  background to home or updates is password-free; returning to a
  protected settings screen still re-gates when settings lock is on,
  and dismissing that gate falls back home. Not pushed/built/
  device-tested yet — verify with settings lock on and App Center set
  to updates-only (or a legacy locked value): cold entry opens home,
  Updates Center and Info check/install work without a password,
  management inside the center and Settings still ask, and background
  return to updates asks nothing while return to Settings does.
- Hidden apps stay in Manul's menus, marked (local only, next update):
  hiding an app no longer removes it from Manul itself. App
  management (every filter, including Launcher/User/System), parental
  controls, app lock, DNS per-app policy, schedules/quotas/location
  app picker, launcher/kiosk settings (console assignments, console
  Home editor, single-app and multi-app approved lists), remote
  management inventory, and the Updates Center all load hidden
  packages with MATCH_ALL and show a "מוסתרת"/"Hidden" badge, so the
  app can be found, managed and unhidden from the same place. Actual
  Home surfaces still exclude hidden apps: console row/drawer/search,
  multi-app kiosk home and folders. Not pushed/built/device-tested
  yet — verify: hide an app, confirm it stays visible with the badge
  in app management and the other menus above, confirm it is absent
  from console/kiosk Home, then unhide it from Manul.
- Scheduled hide/release ledger audit: each source (schedule, preset,
  quota, geofence, manual, remote, watchdog) persists its desired set
  separately and the coordinator persists ownership intent before
  suspending, so a crash mid-apply cannot strand a suspended app with
  no ledger entry to release at the boundary. Android refusing a
  suspend/release is now an error (automation retries in minutes)
  instead of a silent log line that waited for the next boundary.
  Enforcement also works for a Profile Owner, not only Device Owner,
  and hidden apps still classify via MATCH_ALL so a scheduled app that
  is also hidden stays in the ledger. PolicyEnforcementManager.kt and
  PolicyOwnershipRules.kt were brought in from main for this fix.
  Not pushed/built/device-tested yet — verify: schedule blocks an app
  at start and releases it exactly at end (also overnight, after
  reboot mid-window, and with the app also manually hidden/suspended
  by another source, which must keep it blocked after the window).
- Multi-app kiosk Back/default Home fix: Back in the multi-app kiosk
  (and single-app home) no longer finishes Manul Home to the stock
  launcher; it opens the floating menu password gate like the console,
  and Back first closes an open multi-kiosk search. Home-role requests
  unwrap Compose ContextWrappers to the foreground Activity (a wrapped
  context previously fell back to an invalid NEW_TASK role request, so
  the mode could stay on without Manul becoming default Home), default
  status also checks ROLE_HOME held, a launched pending request is
  settled on MainActivity/ManulHomeActivity resume (auto-close UI could
  otherwise strand it), and reaching an active mode that is not default
  Home prompts once from ManulHomeActivity (scheduled/remote entry).
  Not pushed/built/device-tested yet — verify: enable multi-app kiosk
  without Manul as Home, approve the system dialog, press Home and Back
  (must stay in Manul/gate, not stock Home); refuse the dialog (mode
  rolls back); repeat via schedule/remote entry.
- Auto-rotate block clarified and made continuous (local only, next
  update): the switch is now "חסימת סיבוב אוטומטי" / "Block
  auto-rotate" and explains that Manul keeps rotation off, turns it
  back off if another surface re-enables it, and restores the previous
  state when the switch is turned off. `AutoRotateBlock.kt` centralizes
  local/remote enable-disable, snapshots the exact pre-block value
  (refreshing a stale snapshot when rotation is currently on), keeps
  the snapshot until restore is read back, and registers one
  event-driven ContentObserver at app startup (no polling). Active
  status now requires Manul's desired block plus Android's setting
  really being off, so manually turning rotation off no longer looks
  like Manul protection. The floating-menu rotation tile shows
  "חסום במנעול" and explains the block instead of silently fighting
  it. Legacy desired state with no snapshot restores rotation to on
  when disabled instead of leaving it off. Not pushed/built/device-
  tested yet — verify: enable block, try Quick Settings/Android
  Settings/floating tile (rotation returns off / tile says blocked),
  disable block (previous on/off state returns), and repeat remotely
  and after reboot/app restart.
