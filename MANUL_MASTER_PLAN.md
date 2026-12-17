# MANUL_MASTER_PLAN.md

> מסמך אב ותוכנית ביצוע לשדרוג אפליקציית Android `com.manul.lock`.
>
> **מצב:** שלב 0 — סריקה ומיפוי בלבד. אין לבצע שינויי קוד עד לקבלת הוראה מפורשת: "בצע שלב X".
>
> **כלל מחייב:** אין לבנות את האפליקציה מחדש, למחוק מודולים או להחליף ארכיטקטורה קיימת. כל שינוי עתידי יהיה הרחבה/תיקון ממוקד של Kotlin, Jetpack Compose, Room, Device Owner, AccessibilityService, Local VPN והשירותים שכבר קיימים.

## 0.1 בסיס הסריקה והערות על ענפים

- ענף בסיס למסמך זה: `feature/remote-management-rebuild`.
- נקודת בסיס שנבדקה בהשוואת הענפים: `38a03f319a290aea4683196055bf2df3ca9bacde`.
- נבדקו עץ הקבצים של המאגר, כל קובצי `app/src/main/` ברמת המיפוי, המניפסט, קובצי Gradle, קובצי התיעוד, ומודולים מרכזיים בכל אחד משמונת השלבים.
- נבדקה גם תיקיית בדיקות היחידה. נמצאו בדיקות ל-PasswordManager, כללי לוחות זמנים, DNS/VPN, NetFree, מדיניות Device Owner, מסכי הגדרות, מצב בית, מכסות זמן, Watchdog, התקנות ועדכונים ועוד.
- **פיצול ענפים:** `feature/remote-management-rebuild` כולל את מודול Supabase, שירות הסנכרון ושיקוף ההגדרות. `fix/independent-policy-switches` הוא ענף שהתפצל מאותו בסיס ואינו מכיל את כל 120 השינויים שבענף ניהול מרחוק; הוא כולל, בין היתר, שיפורי בעלות על הגבלות, rollback, `AppStateMemory` ושחזור בטוח לאחר התקנה מחדש. אין להניח ששני הענפים כבר משולבים. לפני שלבי מימוש יש לבחור/ליצור בסיס משולב ולשמר את השינויים משניהם.
- לא בוצעה בדיקה פיזית במכשיר ולא הורץ Build בשלב 0. סריקת קוד אינה הוכחה להתנהגות Android/OEM במכשיר אמיתי.

## 0.2 כללי בטיחות ושימור ארכיטקטורה לכל השלבים

1. לשמר את כל הגנות המערכת, החומרה, התקשורת, ה-VPN והנגישות שכבר קיימות. אין להסיר או לצמצם את קטלוג ההגנות הקיים כדי לפשט מסכים.
2. כל תכונה חדשה תהיה כבויה כברירת מחדל, אלא אם היא חלק הכרחי מתהליך הפעלה שהמשתמש אישר במפורש.
3. כל פעולה של Device Owner תיבדק מול `dpm.isDeviceOwnerApp(packageName)`, גרסת Android, תמיכת OEM וההרשאות הרלוונטיות. יש להציג מצב "לא נתמך/נדרשת הרשאה" במקום להציג הצלחה מדומה.
4. **בעלות על מדיניות:** אין לבצע ניקוי גורף של הגבלות Android שלא הוגדרו על ידי Manul. יש להשתמש ב-ownership ledger ובמנגנוני המקורות הקיימים, ולשחרר רק מדיניות שמנעול רשמה כבעלותה. בפרט, אין להסיר מדיניות של Switch, SecureGuard, מנהל אחר או מערכת MDM אחרת.
5. פעולות הסתרה, השעיה, השבתה, הסרת התקנה, שינוי Home קבוע והסרת Device Owner מחייבות בדיקות קדם, אישור מתאים, אימות תוצאה וטיפול בכשל/rollback. אין להבטיח ש-Android מאפשר פעולה בכל מכשיר.
6. אין לשמור סיסמה גלויה או לייצא סיסמה חשופה ב-QR. QR/NFC, אם יתווספו, ישתמשו באסימון/מזהה מאומת ומוגן.
7. כל שינוי בסכמת Room יחייב Migration לא הרסנית ושמירת נתוני משתמש. אין להשתמש ב-`fallbackToDestructiveMigration()` באופן שימחק לוחות זמנים, יומנים או הגדרות קיימות.
8. כל שלב יוגבל לקבצים הנדרשים לאותו שלב בלבד. בסופו: בדיקות רלוונטיות, `./gradlew assembleRelease`, סימון השלמת השלב במסמך, ועצירה.

---

# שלב 1 — התקנה ראשונית, הרשאות מערכת, הגנה עצמית והסרת מנעול

## אפיון מלא לביצוע

### 1.1 אשף התקנה ומסך ניהול התקנה
- בהפעלה ראשונה, כאשר Manul עדיין אינה Device Owner והאשף טרם הושלם, להציג את אשף ההתקנה כמסך פתיחה.
- כפתור "סיים התקנה והמשך לאפליקציה" ואפשרות "דלג זמנית לבדיקות".
- לאחר ההתקנה, מסך קבוע בהגדרות תחת "ניהול התקנה, הרשאות והגנת מנעול", עם אימות סיסמת מנהל כאשר נעילת ההגדרות מופעלת.
- רענון מצב ההרשאות ב-`ON_RESUME`: Device Owner, Accessibility, Overlay, החרגה מחיסכון בסוללה, Local VPN, התראות, גישה לקבצים והתקנת חבילות.
- אשף Device Owner יציע הגדרה מובנית דרך Wireless ADB באמצעות `libadb-android`, לצד העתקת פקודת ADB למחשב. כל תוצאה תאומת באמצעות `isDeviceOwnerApp`.

### 1.2 Anti-Tamper
- מתג ראשי וחמישה תתי-מתגים, כולם `false` כברירת מחדל.
- מניעת הסרת התקנה דרך `setUninstallBlocked`.
- חסימת Force Stop/Disable במסכי פרטי Manul באמצעות Accessibility, ככל שהממשק והגרסה מאפשרים.
- הגנה על מסכי Clear Data/Cache.
- הגנה על מסך כיבוי שירות הנגישות של Manul.
- הגנה על מסך ביטול הרשאת Device Admin/Device Owner.
- יש להציג בבירור אילו הגנות נאכפות ב-Device Owner ואילו הן best-effort של Accessibility.

### 1.3 שחרור מדיניות ואיפוס
- מסך "הסרת מנעול ואיפוס מערכת" מוגן בסיסמת מנהל ובאישור כפול.
- שלוש פעולות נפרדות: איפוס הגדרות תוך השארת Device Owner; בקשת הסרת Device Owner; והסרת האפליקציה לאחר שחרור מדיניות.
- לתכנן פונקציית עזר מרכזית לשחרור מדיניות Manul בלבד, כולל הסתרות/השעיות/הגבלות משתמש/תריס/חסימת הסרה/קיבוע Home.
- לפני הסרת Device Owner יש לוודא שכל מדיניות בבעלות Manul שוחררה בהצלחה. אם Android דוחה `clearDeviceOwnerApp` או מגביל את הפעולה בגרסת/OEM מסוימים, יש לעצור, לדווח ולא להציג הצלחה.
- אין לנקות מדיניות חיצונית או מדיניות שמקור הבעלות שלה אינו ידוע.

## מה כבר קיים בקוד
- `MainActivity.kt`: בחירת מסך פתיחה לפי `onboarding_done`, אשף `OnboardingScreen`, רענון בדיקות הרשאות ב-`ON_RESUME`, והסכמה נפרדת להגנת הסרה בסיסית של Manul.
- `PhoneProvisionerScreen.kt`, `ManulAdbConnectionManager.kt`, `WirelessAdbGuide.kt`: Wireless ADB pairing, חיבור, פקודות אבחון מוגבלות והגדרת Device Owner.
- `ManulProvisioningActivity.kt` ו-`AndroidManifest.xml`: Android Enterprise provisioning intents ורישום Admin Receivers.
- `QuickProtectionScreens.kt`: מסך בדיקת הרשאות/הגדרות מהירות וקוד QR לתהליך Provisioning/איפוס מפעל.
- `ParentalControlAccessibilityService.kt`, `SettingsGuardDecisions.kt`, `AccessibilityWatchdogService.kt`: הגנות מסכי הגדרות ו-Watchdog. קיימים כללי חסימה ל-Force Stop/Clear Data ועוד עבור אפליקציות נבחרות, אך לא הושלם מסלול Anti-Tamper ייעודי מלא עבור Manul.
- `PolicyEnforcementManager.kt`, `SettingPolicyEnforcementManager.kt`, `AppStateMemory.kt` (בענף PR 13): מנגנוני בעלות/שחזור חלקיים למדיניות אפליקציות והגבלות. `AppStateMemory` וגרסאות rollback חדשות נמצאים בענף PR 13 ואינם בהכרח משולבים בענף הבסיס של מסמך זה.
- המניפסט כולל הרשאות רבות: Internet, Boot, Notifications, Exact Alarm, Location, Bluetooth, Overlay, Wi-Fi, Camera ו-Install Packages; שירותי Accessibility ו-VPN רשומים.

## מה צריך לשנות/להוסיף
- לאחד מסך התקנה קבוע בהגדרות עם אותו מקור נתונים של אשף ההתקנה.
- להשלים לוח הרשאות חי ומדויק, כולל בדיקות שאינן קיימות/אינן מוכרזות כרגע במניפסט, ובפרט לוודא דרישות `MANAGE_EXTERNAL_STORAGE` לפי הצורך בפועל.
- להוסיף Anti-Tamper כמודול נפרד עם מתג ראשי וחמישה תתי-מתגים כבויים, תוך שימוש בשירות הנגישות וב-DPM הקיימים.
- להוסיף רישום בעלות לכל שינוי Anti-Tamper כדי שניתן יהיה לשחזרו.
- לבנות מסלול שחרור מרכזי, מדורג ומאומת; אין לממש "נקה הכול" ללא ownership ledger.
- להוסיף בדיקות יחידה לכל החלטת הרשאה/בעלות/שחרור, ובדיקות מכשיר לפעולות שאינן ניתנות לאימות באמולטור.

---

# שלב 2 — Dashboard, מידע וכלים, סיסמאות, תחזוקה וגיבוי

## אפיון מלא לביצוע

### 2.1 מסך הבית
- TopBar עם לוגו ושם "מנעול", כפתור מידע וכלים `(i)` וכפתור גיבוי/שחזור.
- חלונית מידע וכלים: גרסה, מעבר עב/EN, AMOLED Dark/Light, ניהול מרחוק, בדיקת עדכון GitHub, יומן תקלות/בקשת תיקון, גיבוי ושחזור JSON.
- Hero Card המציג מספר הגנות פעילות מתוך כלל ההגנות.
- רשימת הגנות לקריאה בלבד: פעילות ולא פעילות; ללא מתגים במסך הראשי. הצגת הרשימה יכולה להיות מוגנת סיסמה לפי הגדרה.
- כניסה להגדרות ולמרכז העדכונים לפי מדיניות סיסמה.
- מרכז עדכונים נגיש ישירות ממסך הבית.

### 2.2 סיסמאות וסשן
- סיסמת מנהל וסיסמת קיוסק נפרדת ואופציונלית; סיסמת מנהל פותחת גם קיוסק.
- Double Entry בעת יצירה/שינוי.
- סשן מנהל פתוח במהלך ניווט באפליקציה; נעילה ב-`ON_STOP` וב-`ACTION_SCREEN_OFF`. שינוי סיסמה דורש אימות מחדש.
- דיאלוג אחיד: הקלדה עם הצגה/הסתרה ומקלדת מספרית/מלאה, סריקת QR, וזיהוי תג NFC דרך `NfcAdapter.enableReaderMode`.
- QR/NFC לא יכילו סיסמה גלויה: יש לתכנן טוקן מאומת ומוגבל, ולשמור מזהי תג מוצפנים.
- שלושה מתגי סיסמה כבויים כברירת מחדל: כניסה להגדרות, כניסה למרכז עדכונים, צפייה ברשימת ההגנות.

### 2.3 תחזוקה
- מצב תחזוקה זמני של 15 דקות עם השהיה ושחזור מדיניות בבעלות Manul בלבד.
- ניקוי מטמון ופינוי מקום, הפעלה מחדש דרך `dpm.reboot` כאשר מותר.
- יומן תקלות, גיבוי ושחזור JSON.

## מה כבר קיים בקוד
- `MainActivity.kt`: Dashboard, קטגוריות הגנה, מצבי שפה/ערכת נושא, כפתור מידע, ניווט להגדרות, יומן ומרכז עדכונים.
- `PasswordManager.kt`: סיסמת מנהל וקוד קיוסק נפרדים, Double Entry, אימות Hash, מתג נעילת הגדרות ומדיניות גישה למרכז העדכונים.
- `PasswordUi.kt`: דיאלוג סיסמה עם הצגה/הסתרה, מקלדת מספרית/מלאה והזנה כפולה בעת הגדרה.
- `EncryptedPasswordStore` משתמש ב-`securePreferences` של Manul; ערכי הסיסמה נשמרים כ-salt/hash ולא כסיסמה גלויה.
- `ManulApplication.kt`: Room ליומני תקלות, בדיקות התקנה, DNS ונתונים נוספים; טיפול בקריסות.
- `QuickProtectionScreens.kt`: QR לתהליך Provisioning, לא QR של סיסמה.
- מנגנון סשן קיים בתוך `MainActivity` כמצב UI זמני וננעל ב-`ON_STOP`.

## מה צריך לשנות/להוסיף
- להשלים את מבנה Dashboard לקריאה בלבד לפי הדרישה, ולוודא שמספר ההגנות נספר ממקור מצב האכיפה בפועל ולא רק מהעדפות.
- להשלים את חלונית מידע וכלים ואת גיבוי/שחזור JSON בצורה מלאה ומאומתת.
- להוסיף מסך "ניהול ותחזוקה" מאוחד.
- להוסיף `AdminSessionManager` ייעודי ומנגנון נעילה גם ב-`ACTION_SCREEN_OFF`; לא להסתמך רק על state של Compose.
- להוסיף זרימות QR/NFC מאובטחות לסיסמאות, בלי לייצא סוד גלוי. להוסיף בדיקות תוקף/שימוש חוזר/ביטול לטוקנים.
- להוסיף תחזוקה של 15 דקות עם Alarm/receiver לשחזור גם אם התהליך נסגר או המכשיר אותחל.
- להוסיף בדיקות ל-Hash, Double Entry, הרשאות צפייה, נעילת סשן וגיבוי/שחזור.

---

# שלב 3 — מרכז עדכונים חיצוני עצמאי

## אפיון מלא לביצוע
- לפעול גם כאשר Google Play ו-Play Services מושבתים.
- מנוע Google Play דרך `gplayapi`: מצב אנונימי או חשבון Google ייעודי, שמירת פרטי session בצורה מוגנת, התאמת Device Properties, הורדת Split APKs ל-Cache וניקוי קבצים זמניים.
- עדכון עצמי של Manul דרך GitHub Releases API, מוצג בראש הרשימה, עם אימות הורדה/Hash והתקנה דרך PackageInstaller; התקנה ללא אישור משתמש רק כאשר Android ו-Device Owner מאפשרים זאת.
- ממשק עם חיפוש, ניהול/ניתוק חשבון, רשימת מוחרגות, ריענון, סיכום עדכונים, Update All וסינון הכול/משתמש/מערכת.
- כרטיסי עדכון יציגו אייקון, שם, package, מקור, גודל, גרסה מותקנת/חדשה, עדכון והחרגה.

## מה כבר קיים בקוד
- `UpdateCenterManager.kt`: סריקת אפליקציות, Aurora `gplayapi`, מצב Anonymous וחשבון, מקורות Google Play ו-F-Droid, תוצאות חלקיות והורדת APK.
- `GoogleLoginScreen.kt`: WebView להתחברות Google וחילוץ אסימון AAS תוך בדיקת כתובות/הפניות.
- `GitHubUpdateManager.kt`: GitHub Releases, ערוצי Stable/Prebuild, הורדה, בדיקת גודל/Hash ו-APK.
- `AppPackageInstaller.kt`: PackageInstaller והתקנת APK/APKS/XAPK/APKM; דרישת אישור משתמש כאשר אין Device Owner.
- `ManulApplication.kt`: Room לטבלת `ignored_updates`.
- `MainActivity.kt`: מסך מרכז אפליקציות, ניהול חשבון, בדיקת עדכון עצמי וזרימות עדכון.

## מה צריך לשנות/להוסיף
- לבצע בדיקת פערים של כל רכיבי הממשק מול ארבעת האייקונים, מוני העדכונים, החרגות וסינון קבוע; לא להניח שכל פרטי ה-UI הושלמו רק מפני שמנוע ההורדה קיים.
- לאמת טיפול ב-Split APKs והתקנת כל ה-splits באותה Session, ניקוי Cache גם בכשל וביטול.
- לוודא שעדכון עצמי מופיע בראש הרשימה, ושעדכון All מדלג על מוחרגות.
- להשלים הודעות שגיאה ברורות לכל מקור בנפרד, ולוודא שהמודול לא תלוי ב-Play Services.
- בדיקות רשת, חתימה, Hash, גרסאות, split packages והתקנה עם/בלי Device Owner.

---

# שלב 4 — ניהול אפליקציות קבוע

## אפיון מלא לביצוע
- מסך "ניהול התקנה, השבתה והסתרה" עם מוני סה"כ/מושבתות/מוסתרות, חיפוש וארבעה מסננים: הכול, אפליקציות מסך הבית (`ACTION_MAIN + CATEGORY_LAUNCHER`), מערכת (`FLAG_SYSTEM`), משתמש.
- הגנת ליבה קשיחה ל-Manul, Android ו-System UI.
- רכיבי מערכת חיוניים (Settings, Google Play Services, טלפוניה, Installer, Connectivity, Keyboard ועוד) לא יושבתו; לכל היותר הסתרה אם הדבר בטוח ומותר.
- פעולות: הסתרה דרך `setApplicationHidden`, השבתה/הקפאה דרך DPM/PackageManager לפי תמיכה, הסרה דרך PackageInstaller, פתיחה זמנית לאפליקציה מוסתרת והסתרה מחדש ביציאה.
- מסך נפרד לשלושת מצבי Google Play: רגיל, מוסתר, מושבת — עם אזהרות תאימות.
- מסך נפרד להגנת הסרה פרטנית ונעילת Force Stop/Clear Data/Disable דרך Accessibility.

## מה כבר קיים בקוד
- `AppManagementScreens.kt`: קטלוג אפליקציות, חיפוש, מסנני Launcher/User/System/Blocked/Disabled/All/Protected, פעולות הסתרה/השבתה/השעיה/הסרה והגנת הסרה.
- `SystemAppWarning.kt`: אזהרת אפליקציית מערכת והסתרה בלבד.
- `PackageAddedReceiver.kt`: טיפול בהתקנה חדשה ושחזור בחירות.
- `ParentalControlScreen.kt` ו-`ParentalControlAccessibilityService.kt`: כללי Open/Uninstall/Disable/Archive/Force Stop/Clear Data/Clear Cache לפי אפליקציה.
- `PolicyEnforcementManager.kt`: תיאום השעיית חבילות לפי מקורות; מסנן אפליקציות חיוניות.
- בענף PR 13 קיימים `AppStateMemory.kt` ותיקונים לשחזור בחירות רק בהתקנה חדשה ולא בעדכון אפליקציה. יש לשלבם עם ענף הבסיס ולא לדרוס אותם.
- `MainActivity.kt`: כניסה לקטלוג ולמסכי הגנות אפליקציות.

## מה צריך לשנות/להוסיף
- להשלים התאמה מדויקת של מסנני Launcher/System/User ולוודא שמוני הסיכום מתעדכנים אחרי כל פעולה.
- לבדוק הגנת ליבה לפי allow/deny list ברורה, כולל חריגי OEM ויישומים חיוניים; לא לאפשר הסרה/השבתה של חבילות קריטיות.
- להשלים "פתח זמנית" עם שחזור מובטח ב-`finally`, ביציאה מהאפליקציה, באתחול ובקריסה.
- להפריד בין Hidden, Disabled ו-Suspended במודל הנתונים וב-UI; לא להציג אותם כאותה פעולה.
- להוסיף מסך Google Play נפרד עם שלושת המצבים ואימות תוצאה.
- למזג בזהירות את `AppStateMemory` ואת שיפורי הבעלות מענף PR 13, תוך שמירה על מדיניות של מקורות אחרים.
- בדיקות על אפליקציות מערכת/משתמש, התקנה מחדש, עדכון, מצב ללא Device Owner ותגובות OEM.

---

# שלב 5 — לאונצ'רים קבועים, חלונית/תריס הגדרות וטפטים

## אפיון מלא לביצוע

### 5.1 קטגוריה "לאונצ'ר קבוע"
- בחירה בין לאונצ'ר מיוחד/קיוסק, לאונצ'ר PS5/קונסולה, ובנוסף שמירת מצב Single-App Kiosk הקיים כאפשרות נפרדת.
- בחירת אפליקציות שיוצגו בכל פרופיל, כולל אפליקציות מערכת לפי יכולת Android.
- בחירת הפקדים שיוצגו בחלונית ההגדרות של אותו פרופיל.
- הפעלה כמסך בית קבוע באמצעות `addPersistentPreferredActivity` כאשר Manul היא Device Owner; במסלול ללא Device Owner יש להשתמש בבקשת Role/בחירת מסך בית ולא להציג קיבוע שקט.
- אפשרויות פריסה: Grid/רשימה/קרוסלה, מספר עמודות, גודל אייקונים/כרטיסים, הסתרת שמות, מועדפים, שעון/תאריך/סוללה, מצב אופקי ל-Console, ותצוגת מסך מלא.
- מסך בחירת תמונת רקע מהמכשיר, גלריית WebP אופליין, AMOLED Dark ו-Dim Overlay.
- Single-App Kiosk: `setLockTaskPackages`, `startLockTask`, Watchdog, כיוון מסך ו-Keep Screen On, בכפוף למדיניות Android.

### 5.2 חלונית הגדרות בתוך הלאונצ'ר
- שורה עליונה נקייה עם כפתור הגדרות אחד (⚙️).
- פתיחת Dialog/BottomSheet.
- "עריכת הגדרות לאונצ'ר" מוגנת בסיסמת לאונצ'ר/מנהל לפי מתג האבטחה.
- "יציאה למסך רגיל" מוגנת בסיסמת מנהל.
- להציג רק פקדים שסומנו לפרופיל הפעיל: מדיה (קודם/הבא/השהיה דרך MediaSession/AudioManager), בהירות, ווליום, Wi-Fi, Bluetooth, פנס, מיקום וניקוי זיכרון.
- פקדי Wi-Fi/Bluetooth יפעלו לפי API והרשאות; אם Android פותח System Panel במקום לאפשר שינוי ישיר, להציג זאת במפורש.
- מחוות פתיחת החלונית יעבדו גם מתוך אפליקציות פתוחות ככל ש-Accessibility Overlay והרשאות מאפשרים.

## מה כבר קיים בקוד
- `ManulHomeLauncher.kt`: ניהול מצבי Home, `addPersistentPreferredActivity` ל-Device Owner, RoleManager/Settings fallback, שחזור מצב אחרי אתחול ויציאה למסך הבית הרגיל.
- `launcher/ManulHomeActivity.kt`: Activity ייעודית למסך הבית.
- `ManulHomeScreen.kt` ו-`StageNineScreens.kt`: Console, Multi-Kiosk, Single-Kiosk, בחירת אפליקציות, חיפוש, Grid/רשימה, HUD, שעון/תאריך, טפטים ופרטי תצוגה.
- `KioskQuickDrawerActivity.kt`: חלונית מהירה ל-Single-App Kiosk.
- `KioskEdgeOverlay.kt`: רצועות מגע שקופות לפתיחת חלונית בקיוסק יחיד, דרך Accessibility.
- `LauncherRadioPanels.kt`: חלוניות Wi-Fi ו-Bluetooth.
- `StageNineScreens.kt` כולל הגדרות לאונצ'ר/קונסולה ופקדי HUD; `Theme.kt` מכיל פלטת Navy/Steel/Blue קיימת.

## מה צריך לשנות/להוסיף
- ליצור קטגוריית הגדרות נפרדת "לאונצ'ר קבוע" ולרכז בה את כל פרופילי הבית, האפליקציות והפקדים.
- לאחד את ההגדרות הקיימות של Console/Multi-Kiosk/Single-Kiosk בלי למחוק יכולות קיימות.
- להוסיף מודל פרופיל מפורש הכולל mode, app allowlist, layout, wallpaper והפקדים המותרים.
- להחליף את שורת ה-HUD הקיימת כך שתציג רק כפתור הגדרות אחד, לפי הדרישה; להעביר Wi-Fi/BT/פקדים לחלונית.
- להרחיב את החלונית כך שתפעל גם ב-Special Kiosk וגם ב-PS5/Console, ולא רק ב-Single-App Kiosk.
- להוסיף אימות נפרד לפעולות עריכה ויציאה, תוך שימוש ב-PasswordManager ולא בשערים מקבילים.
- להוסיף בקרת MediaSession אמיתית, בהירות, ווליום, פנס, מיקום וניקוי זיכרון; להציג פקדים רק אם סומנו לפרופיל.
- להרחיב מחוות Edge בצורה שלא תפריע למגע/ניווט באפליקציות, ולהוסיף fallback ברור אם שירות הנגישות או Overlay אינם זמינים.
- לוודא שאין כפילות בין מצב קבוע לבין מצב מתוזמן; המצב הקבוע הוא מקור הבסיס שאליו חוזרים.

---

# שלב 6 — מנוע ניהול זמנים דינמי

## אפיון מלא לביצוע

### 6.1 הסרת תבניות
- להסיר מממשק ניהול הזמנים וממנוע ההפעלה את מצב שבת/חג האוטומטי ואת התבניות המובנות מראש (לימודים, לילה, ניווט/רכב וכדומה).
- לא למחוק לוחות זמנים אישיים, נתוני משתמש או מנגנוני מכסות/Geofence שאינם חלק מהתבניות, אלא אם יתברר שהם מתנגשים ויידרש אישור נפרד.
- לבצע Migration שמנקה/מנטרל רק תבניות מובנות ומצב שבת, ולא מוחק נתוני משתמש.

### 6.2 טופס כלל אחיד
- שלב א': בחירת ימים בשבוע ושעות התחלה/סיום, כולל חציית חצות.
- שלב ב': בחירת מצב מסך בית: "מסך בית רגיל", "לאונצ'ר מיוחד (קיוסק)", "לאונצ'ר קונסולה (PS5/Oganesson)".
- שלב ג': בחירת אפליקציות:
  - במסך רגיל: לכל אפליקציה מצב רגיל / הסתרה מלאה (`setApplicationHidden`) / הקפאה אפורה (`setPackagesSuspended`).
  - בלאונצ'ר מיוחד/קונסולה: בחירת אפליקציות שיוצגו בשעות הכלל, כולל מערכת לפי תאימות.
- שלב ד': כפתור "תוספים ופקדים בתריס ההגדרות" מוצג רק עבור לאונצ'ר מיוחד/קונסולה; מתגים עצמאיים: נגן מדיה, בהירות, ווליום, Wi-Fi, Bluetooth, פנס, מיקום וניקוי זיכרון.
- בסיום חלון הזמן יש חזרה אוטומטית לפרופיל הבסיס הקבוע ולמדיניות האפליקציות הקבועה.
- כללים מתוזמנים גוברים זמנית על הקבועים; יש להגדיר קדימות ברורה במקרה של חפיפה בין כללים.

### 6.3 מנוע תזמון
- להשתמש ב-`AlarmManager` וב-`PendingIntent` מאובטח, עם Exact Alarm רק לאחר בדיקת הרשאה.
- לחשב גבולות זמן, לתמוך בימים/שעות/חציית חצות/שינוי אזור זמן/שעון קיץ.
- שחזור לאחר Boot, עדכון חבילה ושינוי שעה/אזור זמן.
- לשמור מצב בסיס לפני החלת כלל, ליישם רק מדיניות שבבעלות כלל Manul, ולשחזר בסוף החלון או בעת כיבוי הכלל.
- במקרה של כשל חלקי: rollback ככל האפשר, תיעוד ביומן, ולהשאיר את המכשיר במצב בטוח ומובן.

## מה כבר קיים בקוד
- `WeeklyScheduleDatabase.kt`: Room entities ל-`weekly_schedules`, טווחי שעות, אפליקציות, presets, מכסות ו-Geofence.
- `WeeklyScheduleRules.kt`: חישוב ימים, טווחים, חציית חצות, חלונות פעילים וגבול הזמן הבא.
- `ScheduleBoundaryReceiver.kt`: AlarmManager, Exact Alarm, Boot, שינוי שעה/אזור זמן ועדכון חבילה.
- `StageTenAutomation.kt`: הפעלת מקורות הגבלות, שינוי Home מתוזמן, מכסות, Geofence, presets ומצב שבת/חגים.
- `StageTenScreen.kt`: מסך ניהול לוחות זמנים, כללים, presets, quotas ו-Geofence.
- `ManulHomeLauncher.kt` ו-`ManulHomeActivity.kt`: מצב Home מתוזמן גובר על מצב קבוע.
- `PolicyEnforcementManager.kt`: מקור `SCHEDULE` להקפאת אפליקציות, אך אין במודל הנוכחי את שלושת מצבי האפליקציה לכל כלל.

## מה צריך לשנות/להוסיף
- לפצל בתפריט הראשי בין "לאונצ'ר קבוע" לבין "ניהול זמנים".
- לבנות טופס יצירה/עריכה אחד עם שלבים A-D, ולהציג שלב D רק במצבי Launcher הרלוונטיים.
- להרחיב את סכמת Room לכלל כך שתשמור מצב לכל package (רגיל/מוסתר/מושעה) או רשימת אפליקציות לתצוגה, וכן פקדים מהירים לכל כלל.
- לשמור פרופיל קבוע כבסיס ופרופיל מתוזמן כ-override זמני; לא להשתמש ב-`HOME_EXIT_OVERRIDE` כתחליף למודל פרופילים.
- להגדיר resolver חד-משמעי לחפיפת כללים ולקדימות בין כלל מתוזמן, מדיניות ידנית, הגנות מערכת ומקורות חיצוניים.
- להסיר רק presets מובנים ומצב שבת/חג; לנקות מסכי UI, entities/קבועים/קוד חישוב ונתוני ברירת מחדל לאחר Migration בטוחה.
- לשמור את AlarmManager הקיים, להרחיב את בדיקותיו ולוודא re-arm אחרי כל שינוי/אתחול.
- להוסיף בדיקות לכל חפיפת כללים, שינוי שעה, חציית חצות, חזרה למצב בסיס, rollback והיעדר הרשאות.
- להוסיף בדיקות מכשיר לפעולות DPM של hide/suspend ולשליטה ב-Home.

---

# שלב 7 — ניהול NetFree, חסימת אתרים, Local VPN והגנות דפדפן

## אפיון מלא לביצוע
- מסך NetFree מאוחד: בדיקת חיבור חיה, ריענון, מתג "NetFree בלבד" כבוי כברירת מחדל; מונה/רשימת תעודות; התקנה/הסרה רק עם אימות תמיכה והרשאה.
- ניהול רשימות חסימה מקומיות תחת `filesDir/blocklists/`, טעינה למבני Set, ריענון עם מקור ראשי וגיבוי GitLab, שמירה של הגרסה התקינה האחרונה במקרה כשל.
- קטגוריות רשימות: תוכן לא מתאים, הימורים, רשתות חברתיות/וידאו, שירותי עקיפת סינון, אתרים מזיקים/מתחזים, פרסומות/מעקב.
- רשימות אישיות: blacklist כולל תתי-דומיינים ו-whitelist עם קדימות מוגדרת.
- הגנות דפדפן כבויות כברירת מחדל: Incognito ב-Chrome דרך Application Restrictions ובדפדפנים אחרים דרך Accessibility; SafeSearch דרך DNS; חסימת In-App Browser/Custom Tabs לפי כללים.
- ניהול סינון VPN לפי אפליקציה: כל אפליקציה מסומנת עוברת VPN; אפליקציה שלא סומנה מוחרגת דרך `addDisallowedApplication`.

## מה כבר קיים בקוד
- `DnsFilteringScreen.kt`: מסך DNS/VPN, מצב NetFree בלבד, רשימות אישיות, אפליקציות, הגדרות SafeSearch ומצב Incognito.
- `ManulVpnService.kt` ו-`VpnPacketCodec.kt`: Local VPN, ניתוח DNS, החלטות חסימה, החרגות לפי אפליקציה, רשימות ויומן.
- `DnsFilterListWorker.kt`: הורדת רשימות עם fallback, מגבלות גודל/מספר דומיינים ושמירת רשימות פעילות.
- `NetFreeCertificateManager.kt`: בדיקת חיבור, הורדת תעודה, בדיקת תעודה מותקנת וטביעת SHA-256.
- `ChromeIncognitoPolicy.kt`: Application Restrictions ל-Chrome תוך שמירת בעלות על המדיניות.
- `ParentalControlAccessibilityService.kt`, `ManulBrowserScreen.kt`, `StageSevenRules.kt`: הגנות מדיה/דפדפן/WhatsApp וכללי URL.
- קיימות בדיקות יחידה ל-DNS, VPN packet codec, NetFree, SafeSearch/Incognito וחוקי דפדפן.

## מה צריך לשנות/להוסיף
- לאחד את מסכי NetFree ותעודות למסך אחד ברור.
- לבדוק מול המקור את רשימת התעודות המבוקשת. הקוד שנסרק מציג מנהל תעודה יחיד/מקור תעודה, ולא הוכחה לניהול מלא של עשר תעודות RSA/ECDSA/X2. להוסיף קטלוג רק לאחר אימות fingerprints ומקורות רשמיים; לא להתקין תעודות לא מאומתות.
- לוודא שכל רשימות HaGeZi המבוקשות והגיבויים המדויקים מוגדרים; לא להסתפק ברשימות seed קצרות.
- להעביר קבצים ל-`filesDir/blocklists/` אם אינם נשמרים שם כרגע, תוך שמירה על cache ורשימה תקינה אחרונה.
- להוסיף UI למצב עדכון, זמן עדכון אחרון, מספר דומיינים, מקור fallback ושגיאות.
- לבדוק שכל אפליקציה מקבלת מצב VPN צפוי; לא להציג "עובר סינון" אם ה-VPN לא פעיל בפועל.
- להשלים Incognito בדפדפנים אחרים ו-In-App Browser/Custom Tabs לפי יכולות Accessibility בפועל.
- בדיקות מכשיר לאימות תעודות, DoH, DNS over IPv6, VPN reconnect, split tunneling וגרסאות Android/OEM.

---

# שלב 8 — ניהול מרחוק רב-מכשירי, צ'אט ושדרוג UI/UX

## אפיון מלא לביצוע

### 8.1 מכשיר מנוהל
- מזהה מכשיר ניתן לעריכה וקבלת בקשות צימוד ממנהל.
- כאשר ניהול פעיל: כרטיס סטטוס, כפתור "הגדרות ניהול ושליטה" מוגן, בקשת אישור כניסה זמנית ל-15 דקות, וצ'אט קבוע עם המנהל.
- יש להפריד בין אישור צימוד, אישור כניסה זמני, הרשאות שליטה ופעולות שדורשות אישור מקומי.

### 8.2 מנהל
- ניהול מספר מכשירים במקביל עם שם ומזהה.
- שיקוף מצב ממשק: להציג ולערוך את snapshot של המכשיר שנבחר בלבד, עם סרגל חיווי קבוע.
- שינויים נשמרים כטיוטה; רק לחיצה על Save שולחת batch. יש להציג לכל פעולה תוצאה מאושרת/נכשלה מהמכשיר.
- נעילת חירום מרחוק `dpm.lockNow` והודעת מסך נעילה, רק אם המכשיר תומך והרשאת Device Owner פעילה.
- צ'אט דו-כיווני והתראות מערכת.

### 8.3 עיצוב
- AMOLED Dark כברירת מחדל: רקע `#000000`, כרטיסים `#0D1117`/`#161B22`, מסגרות `#28303D`, כחול `#2563EB`/`#3B82F6`, כסף `#94A3B8`.
- Light Mode, עברית/אנגלית, אייקונים מעוגלים, כרטיסיות מקובצות, ריווח למסכים קטנים ואנימציות קלות בלבד.

## מה כבר קיים בקוד
- בענף `feature/remote-management-rebuild`: `SupabaseRemoteManagementScreen.kt`, `SupabaseRemoteManagementService.kt`, `SupabaseRemoteRepository.kt`, `SupabaseRemoteConfig.kt` ו-`RemoteSettingsMirrorSession.kt`.
- `SupabaseRemoteRepository.kt`: Auth, רישום מכשירים, heartbeat, pairing requests, קריאת בקשות ועדכוני מצב.
- `SupabaseRemoteManagementService.kt`: שירות רקע לסנכרון מכשיר מנוהל, heartbeat ועיבוד פקודות.
- `RemoteSettingsMirrorSession.kt`: snapshot, טיוטות, preview, discard ויצירת command batch; אין כאן הבטחה לעסקה אטומית בצד Android.
- `RemoteManagementScreen.kt`: קיים גם מסך/שירות ניהול מרחוק ותיק. יש לבדוק ולבחור נתיב ניווט יחיד או לשמור תאימות, כדי למנוע שני מסלולי ניהול מתחרים.
- קיימות בדיקות `RemoteDraftKeyTest` ו-`RemoteSettingsMirrorSessionTest`, ומסמכי תכנון/הגדרה ב-`docs/`.
- בוצעה בעבר הקשחת Supabase/RLS בענף העבודה הרלוונטי; אין לשנות סכמת backend או הרשאות בלי ממצא טכני ברור.

## מה צריך לשנות/להוסיף
- לוודא ש-`MainActivity` פותח את מסך Supabase הנכון, וש-`BootCompletedReceiver` מפעיל את השירות המתאים בלבד.
- לבדוק את כל מסלול pairing מקצה לקצה: יצירת בקשה, הצגתה במכשיר, אישור/דחייה, עדכון סטטוס, התראה וחיבור חוזר.
- להוסיף התראות Android לבקשות pairing ולבקשות אישור כניסה, עם Notification Channels והרשאות.
- להשלים צ'אט דו-כיווני רציף עם מסד נתונים/ערוץ מאובטח, סטטוס שליחה וקבלה והתראות.
- לוודא שמנהל רואה רק את המכשיר הנבחר; כל draft מקושר ל-deviceId ול-stateVersion, ושינויים נדחים אם ה-snapshot התיישן.
- להוסיף תוצאות פקודה לכל פעולה: pending/success/error, הודעת שגיאה, זמן, ויכולת retry בטוחה.
- לוודא שפקודות רגישות כגון lockNow/הגדרות אבטחה דורשות הרשאה מתאימה ואישור לפי מדיניות.
- לאחד את מסכי העיצוב לפי Security Navy & Steel, בלי לשכתב את כל האפליקציה ובלי לפגוע בתפעול/נגישות.

---

## 0.3 מפת קבצים מרכזית לפי שלבים

| תחום | קבצים/מודולים עיקריים |
|---|---|
| תשתית, הרשאות ומניפסט | `AndroidManifest.xml`, `app/build.gradle.kts`, `ManulApplication.kt`, `ManulProvisioningActivity.kt`, `ManulAdminComponent.kt` |
| שלב 1 | `MainActivity.kt`, `QuickProtectionScreens.kt`, `PhoneProvisionerScreen.kt`, `ManulAdbConnectionManager.kt`, `WirelessAdbGuide.kt`, `ParentalControlAccessibilityService.kt`, `AccessibilityWatchdogService.kt`, `PolicyEnforcementManager.kt`, `SettingPolicyEnforcementManager.kt` |
| שלב 2 | `MainActivity.kt`, `PasswordUi.kt`, `security/PasswordManager.kt`, `ManulApplication.kt`, יומנים וגיבוי |
| שלב 3 | `UpdateCenterManager.kt`, `GitHubUpdateManager.kt`, `GoogleLoginScreen.kt`, `AppPackageInstaller.kt`, `MainActivity.kt` |
| שלב 4 | `AppManagementScreens.kt`, `AppStateMemory.kt` (ענף PR 13), `PackageAddedReceiver.kt`, `SystemAppWarning.kt`, `ParentalControlScreen.kt`, `PolicyEnforcementManager.kt` |
| שלב 5 | `ManulHomeLauncher.kt`, `launcher/ManulHomeActivity.kt`, `ManulHomeScreen.kt`, `StageNineScreens.kt`, `KioskQuickDrawerActivity.kt`, `KioskEdgeOverlay.kt`, `LauncherRadioPanels.kt`, `Theme.kt` |
| שלב 6 | `WeeklyScheduleDatabase.kt`, `WeeklyScheduleRules.kt`, `ScheduleBoundaryReceiver.kt`, `StageTenAutomation.kt`, `StageTenScreen.kt`, `PolicyEnforcementManager.kt`, `ManulHomeLauncher.kt` |
| שלב 7 | `DnsFilteringScreen.kt`, `ManulVpnService.kt`, `VpnPacketCodec.kt`, `DnsFilterListWorker.kt`, `NetFreeCertificateManager.kt`, `ChromeIncognitoPolicy.kt`, `ManulBrowserScreen.kt`, `ParentalControlAccessibilityService.kt` |
| שלב 8 | `SupabaseRemoteManagementScreen.kt`, `SupabaseRemoteManagementService.kt`, `SupabaseRemoteRepository.kt`, `SupabaseRemoteConfig.kt`, `RemoteSettingsMirrorSession.kt`, `RemoteManagementScreen.kt`, `BootCompletedReceiver.kt`, מסמכי `docs/` ומיגרציות Supabase |

## 0.4 בדיקות קיימות שזוהו

נמצאו בדיקות יחידה עבור: `PasswordManager`, `WeeklyScheduleRules`, `DailyQuotaRules`, `ShabbatHolidayRules`, `DnsFilterPolicy`, `VpnPacketCodec`, `NetFreeCertificateManager`, `NetFreeNetworkStatus`, `PolicyOwnershipRules`, `SettingRestrictionOwnership`, `SettingsGuardDecisions`, `HomeModeActive`, `WatchdogRules`, `StageSevenRules`, `StageNineRules`, `GoogleLogin`, `AppCenterGitHubUpdate`, `ApkDownloadValidation`, `CaptureRestrictions`, `MobileDataPolicy`, `FrpAccountId`, `NfcControlLabels`, `WifiFilter`, `DownloadProgress`, ו-`WhatsAppStatusViewer`. בענף Supabase נוספו בדיקות למודל טיוטת השיקוף.

## 0.5 סדר ביצוע עתידי

- [ ] שלב 1 — התקנה, הרשאות, Anti-Tamper ושחרור בטוח.
- [ ] שלב 2 — Dashboard, סיסמאות, תחזוקה וגיבוי.
- [ ] שלב 3 — מרכז עדכונים חיצוני.
- [ ] שלב 4 — ניהול אפליקציות קבוע.
- [ ] שלב 5 — לאונצ'רים קבועים וחלונית פקדים.
- [ ] שלב 6 — מנוע ניהול זמנים דינמי.
- [ ] שלב 7 — NetFree, DNS, VPN והגנות דפדפן.
- [ ] שלב 8 — ניהול מרחוק, צ'אט ועיצוב.

**אין לסמן שלב כבוצע לפני שינוי הקוד, בדיקות רלוונטיות ו-`./gradlew assembleRelease` מוצלח. לאחר השלמת שלב יש לעצור ולהמתין להוראה הבאה.**
