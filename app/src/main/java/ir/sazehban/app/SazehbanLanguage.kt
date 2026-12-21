package ir.sazehban.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import android.content.Context

enum class SazehbanLanguage(val code: String, val nativeName: String, val isRtl: Boolean) {
    PERSIAN("fa", "فارسی", true),
    ARABIC("ar", "العربية", true),
    ENGLISH("en", "English", false);

    fun next(): SazehbanLanguage = when (this) {
        PERSIAN -> ARABIC
        ARABIC -> ENGLISH
        ENGLISH -> PERSIAN
    }

    fun text(persian: String, arabic: String, english: String): String = when (this) {
        PERSIAN -> persian
        ARABIC -> arabic
        ENGLISH -> english
    }

    companion object {
        fun fromCode(code: String?): SazehbanLanguage =
            entries.firstOrNull { it.code == code } ?: PERSIAN

        fun load(context: Context): SazehbanLanguage =
            fromCode(context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .getString("app_language", "fa"))

        fun save(context: Context, language: SazehbanLanguage) {
            context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .edit().putString("app_language", language.code).apply()
        }
    }
}

val LocalSazehbanLanguage = staticCompositionLocalOf { SazehbanLanguage.PERSIAN }

private val translations: Map<String, Pair<String, String>> = mapOf(
    "نام پروژه فعال" to ("اسم المشروع الحالي" to "Active project name"),
    "دسترسی سریع" to ("الوصول السريع" to "Quick access"),
    "＋ ثبت هزینه جدید" to ("＋ تسجيل مصروف جديد" to "＋ Add expense"),
    "مدیریت و انتخاب پروژه‌ها" to ("إدارة المشاريع واختيارها" to "Manage and select projects"),
    "نام پروژه جدید" to ("اسم المشروع الجديد" to "New project name"),
    "مثلاً ساختمان مسکونی آفتاب" to ("مثال: مبنى سكني آفتاب" to "e.g. Aftab residential building"),
    "＋ افزودن و ذخیره پروژه" to ("＋ إضافة المشروع وحفظه" to "＋ Add and save project"),
    "پروژه فعال" to ("المشروع النشط" to "Active project"),
    "ثبت هزینه جدید" to ("تسجيل مصروف جديد" to "Add new expense"),
    "شرح هزینه" to ("وصف المصروف" to "Expense description"),
    "مبلغ به تومان" to ("المبلغ بالتومان" to "Amount in toman"),
    "ذخیره هزینه" to ("حفظ المصروف" to "Save expense"),
    "تنظیم قرارداد پیمانکار" to ("إعداد عقد المقاول" to "Set up contractor contract"),
    "فرم عمومی قرارداد پیمانکاری؛ موارد ستاره‌دار برای ثبت اولیه ضروری‌اند." to ("نموذج عام لعقد المقاولة؛ الحقول المعلّمة بنجمة مطلوبة للتسجيل الأولي." to "General contractor agreement form; starred fields are required for initial registration."),
    "۱. مشخصات طرفین" to ("١. بيانات الأطراف" to "1. Parties' details"),
    "۲. موضوع و مبلغ قرارداد" to ("٢. موضوع العقد وقيمته" to "2. Contract subject and amount"),
    "۳. شرح فنی و تعهدات" to ("٣. الوصف الفني والالتزامات" to "3. Technical description and obligations"),
    "ذخیره قرارداد" to ("حفظ العقد" to "Save contract"),
    "هنوز قراردادی ثبت نشده است." to ("لم يتم تسجيل أي عقد بعد." to "No contracts have been registered yet."),
    "چاپ قرارداد / ذخیره PDF" to ("طباعة العقد / حفظ PDF" to "Print contract / Save PDF"),
    "درباره سازه‌بان" to ("حول سازه‌بان" to "About Sazehban"),
    "تیم سازنده: گروه فنی و مهندسی رایکا" to ("فريق التطوير: مجموعة رايكا الفنية والهندسية" to "Developer: Raika Technical & Engineering Group"),
    "با کمک هوش مصنوعی ChatGPT" to ("بمساعدة الذكاء الاصطناعي ChatGPT" to "With assistance from ChatGPT AI"),
    "گزارش‌گیری و پشتیبان‌گیری" to ("التقارير والنسخ الاحتياطي" to "Reports & backups"),
    "دریافت گزارش PDF و چاپ" to ("إنشاء تقرير PDF وطباعته" to "Export PDF report & print"),
    "خروجی اکسل (CSV)" to ("تصدير Excel (CSV)" to "Export spreadsheet (CSV)"),
    "تهیه نسخه پشتیبان" to ("إنشاء نسخة احتياطية" to "Create backup"),
    "بازیابی نسخه پشتیبان" to ("استعادة النسخة الاحتياطية" to "Restore backup"),
    "هنوز هزینه‌ای ثبت نشده است." to ("لم يتم تسجيل أي مصروف بعد." to "No expenses have been recorded yet."),
    "حسابداری و پرداخت‌های پروژه" to ("محاسبة ومدفوعات المشروع" to "Project accounting & payments"),
    "حالت امن: احراز هویت سازمانی به سرور متصل نیست." to ("الوضع الآمن: لم يتم ربط التحقق المؤسسي بالخادم." to "Safe mode: organization authentication is not connected to the server."),
    "تعریف استادکار / پیمانکار" to ("إضافة عامل متخصص / مقاول" to "Add tradesperson / contractor"),
    "نام استادکار" to ("اسم العامل المتخصص" to "Tradesperson name"),
    "تخصص / شرح کار" to ("التخصص / وصف العمل" to "Trade / work description"),
    "مبلغ کل قرارداد (تومان)" to ("إجمالي قيمة العقد (تومان)" to "Total contract amount (toman)"),
    "ذخیره پیش‌نویس استادکار" to ("حفظ مسودة بيانات العامل" to "Save tradesperson draft"),
    "ثبت هر مرحله پرداخت" to ("تسجيل كل دفعة" to "Record each payment stage"),
    "حذف قفل است" to ("الحذف مقفل" to "Deletion locked"),
    "مبلغ این مرحله (تومان)" to ("مبلغ هذه الدفعة (تومان)" to "This payment amount (toman)"),
    "شرح / شماره رسید" to ("الوصف / رقم الإيصال" to "Description / receipt number"),
    "ثبت پرداخت — قفل امنیتی فعال" to ("تسجيل الدفع — قفل الأمان مفعّل" to "Record payment — security lock enabled"),
    "جست‌وجوی استادکار با نام" to ("البحث عن عامل بالاسم" to "Search tradesperson by name"),
    "ریز پرداخت‌ها" to ("تفاصيل المدفوعات" to "Payment details"),
    "ثبت هزینه توسط کارمند" to ("تسجيل مصروف بواسطة الموظف" to "Employee expense submission"),
    "نام ثبت‌کننده" to ("اسم المسجل" to "Submitted by"),
    "فروشنده، فاکتور یا توضیح" to ("البائع أو الفاتورة أو ملاحظات" to "Vendor, invoice or notes"),
    "گفتار به متن تبدیل می‌شود؛ مبلغ و شرح را بازبینی کنید. هزینه تا تأیید نهایی قطعی نیست." to ("سيتم تحويل الصوت إلى نص؛ راجع المبلغ والوصف. لا يصبح المصروف نهائياً قبل الاعتماد." to "Speech is converted to text; review the amount and description. The expense is not final until approved."),
    "ارسال برای تأیید" to ("إرسال للمراجعة" to "Submit for approval"),
    "گردش تأیید هزینه‌ها" to ("مسار اعتماد المصروفات" to "Expense approval workflow"),
    "حسابدار ابتدا بررسی می‌کند؛ سپس مدیر تأیید نهایی می‌دهد." to ("يراجع المحاسب أولاً، ثم يمنح المدير الاعتماد النهائي." to "The accountant reviews first; the manager gives final approval."),
    "مرکز عملیات سازه‌بان" to ("مركز عمليات سازه‌بان" to "Sazehban Operations Center"),
    "متره، برآورد مصالح و پیشرفت پروژه" to ("حصر الكميات وتقدير المواد وتقدم المشروع" to "Quantity takeoff, materials estimate & project progress"),
    "هشدار: چک نزدیک سررسید" to ("تنبيه: شيك يقترب موعد استحقاقه" to "Alert: check nearing due date"),
    "افزودن پروژه" to ("إضافة مشروع" to "Add project"),
    "نام پروژه" to ("اسم المشروع" to "Project name"),
    "نشانی" to ("العنوان" to "Address"),
    "بودجه به تومان" to ("الميزانية بالتومان" to "Budget in toman"),
    "ذخیره پروژه" to ("حفظ المشروع" to "Save project"),
    "حذف" to ("حذف" to "Delete"),
    "ثبت کارمند و مبنای قرارداد دستمزد" to ("تسجيل الموظف وأساس عقد الأجر" to "Register employee & pay terms"),
    "نام و نام خانوادگی" to ("الاسم الكامل" to "Full name"),
    "شماره تماس" to ("رقم الهاتف" to "Phone number"),
    "سمت / تخصص" to ("المنصب / التخصص" to "Position / trade"),
    "پروژه محل خدمت" to ("مشروع العمل" to "Assigned project"),
    "نوع قرارداد پرداخت" to ("نوع عقد الأجر" to "Payment contract type"),
    "مبلغ پایه قرارداد به تومان" to ("الأجر الأساسي بالتومان" to "Base pay (toman)"),
    "روز کاری ماهانه" to ("أيام العمل شهرياً" to "Working days per month"),
    "ساعت موظفی روزانه" to ("ساعات العمل اليومية" to "Daily required hours"),
    "ضریب اضافه‌کاری توافق‌شده" to ("معامل العمل الإضافي المتفق عليه" to "Agreed overtime multiplier"),
    "ذخیره کارمند" to ("حفظ الموظف" to "Save employee"),
    "حذف کارمند" to ("حذف الموظف" to "Delete employee"),
    "ثبت ساعت ورود و خروج" to ("تسجيل وقت الحضور والانصراف" to "Record check-in and check-out"),
    "ابتدا کارمند ثبت کن." to ("سجل موظفاً أولاً." to "Register an employee first."),
    "نام دقیق کارمند" to ("الاسم الكامل للموظف" to "Exact employee name"),
    "ثبت ورود" to ("تسجيل الحضور" to "Check in"),
    "ثبت خروج" to ("تسجيل الانصراف" to "Check out"),
    "سوابق حضور و غیاب" to ("سجل الحضور والانصراف" to "Attendance history"),
    "ثبت چک و پیگیری سررسید" to ("تسجيل الشيك ومتابعة الاستحقاق" to "Register check & track due date"),
    "شماره چک" to ("رقم الشيك" to "Check number"),
    "بانک / شعبه" to ("البنك / الفرع" to "Bank / branch"),
    "سررسید به شکل YYYY-MM-DD" to ("تاريخ الاستحقاق بصيغة YYYY-MM-DD" to "Due date in YYYY-MM-DD format"),
    "طرف حساب / در وجه" to ("المستفيد / لأمر" to "Payee"),
    "ذخیره چک" to ("حفظ الشيك" to "Save check"),
    "برآورد دستمزد از قرارداد و کارکرد" to ("تقدير الأجور حسب العقد وساعات العمل" to "Estimate wages from contract and attendance"),
    "برآورد مقدماتی است؛ مقدار قطعی سازه باید از نقشه اجرایی و تأیید مهندس محاسب به دست آید." to ("هذا تقدير أولي؛ يجب تحديد الكميات النهائية من المخططات التنفيذية واعتماد المهندس الإنشائي." to "Preliminary estimate; final structural quantities must come from execution drawings and the structural engineer's approval."),
    "شهر محل اجرای پروژه" to ("مدينة تنفيذ المشروع" to "Project city"),
    "افزودن شهر دیگر" to ("إضافة مدينة أخرى" to "Add another city"),
    "استفاده از شهر جدید" to ("استخدام المدينة الجديدة" to "Use new city"),
    "قیمت‌ها و دستمزدهای واردشده برای هر شهر جداگانه ذخیره می‌شوند." to ("يتم حفظ الأسعار والأجور المدخلة بشكل منفصل لكل مدينة." to "Entered prices and wages are saved separately for each city."),
    "مشخصات زمین و ساختمان" to ("بيانات الأرض والمبنى" to "Land & building details"),
    "مساحت زمین (مترمربع)" to ("مساحة الأرض (متر مربع)" to "Land area (m²)"),
    "درصد سطح اشغال" to ("نسبة إشغال الأرض" to "Site coverage percentage"),
    "تعداد طبقات روی زمین" to ("عدد الطوابق فوق الأرض" to "Above-ground floors"),
    "تعداد زیرزمین" to ("عدد الطوابق السفلية" to "Basement floors"),
    "ارتفاع متوسط هر طبقه (متر)" to ("متوسط ارتفاع الطابق (متر)" to "Average floor height (m)"),
    "درصد پرت مصالح" to ("نسبة هدر المواد" to "Material waste percentage"),
    "نتیجه زیربنا" to ("نتيجة المساحة المبنية" to "Built-up area result"),
    "ذخیره مشخصات" to ("حفظ البيانات" to "Save details"),
    "متره مصالح و قیمت" to ("حصر المواد والأسعار" to "Material takeoff & pricing"),
    "نشانی منبع قیمت JSON" to ("عنوان مصدر الأسعار JSON" to "JSON price source URL"),
    "به‌روزرسانی خودکار قیمت‌ها" to ("تحديث الأسعار تلقائياً" to "Automatic price updates"),
    "ضریب مصرف به ازای هر مترمربع" to ("معدل الاستهلاك لكل متر مربع" to "Consumption per square metre"),
    "قیمت‌گذاری دستی" to ("التسعير اليدوي" to "Manual pricing"),
    "جمع اقلام قیمت‌گذاری‌شده" to ("إجمالي البنود المسعّرة" to "Total priced items"),
    "اقلام با قیمت صفر در جمع وارد نمی‌شوند." to ("لا تُحتسب البنود ذات السعر الصفري في الإجمالي." to "Zero-priced items are excluded from the total."),
    "ذخیره ضرایب و قیمت‌ها" to ("حفظ المعاملات والأسعار" to "Save factors & prices"),
    "گزارش پیشرفت فیزیکی" to ("تقرير التقدم الفعلي" to "Physical progress report"),
    "درصد هر مرحله را مطابق کار واقعی کارگاه تعیین کن؛ وزن مراحل مجموعاً ۱۰۰ درصد است." to ("حدد نسبة كل مرحلة وفق العمل الفعلي في الموقع؛ يجب أن يكون مجموع الأوزان ١٠٠٪." to "Set each stage percentage to match actual site work; stage weights must total 100%."),
    "پیشرفت کل پروژه" to ("إجمالي تقدم المشروع" to "Overall project progress"),
    "ذخیره گزارش پیشرفت" to ("حفظ تقرير التقدم" to "Save progress report"),
    "خانه" to ("الرئيسية" to "Home"),
    "پروژه" to ("المشاريع" to "Projects"),
    "هزینه‌ها" to ("المصروفات" to "Expenses"),
    "قراردادها" to ("العقود" to "Contracts"),
    "مالی" to ("المالية" to "Finance"),
    "عملیات" to ("العمليات" to "Operations"),
    "مدیریت هوشمند ساخت‌وساز" to ("الإدارة الذكية للبناء" to "Smart Construction Management"),
    "نظم بیشتر، کنترل دقیق‌تر" to ("تنظيم أفضل وتحكم أدق" to "Better Organization, Greater Control"),
    "داشبورد مدیریتی پروژه‌های شما" to ("لوحة إدارة مشاريعك" to "Your Project Management Dashboard"),
    "مدیریت پروژه" to ("إدارة المشاريع" to "Project Management"),
    "ثبت و پیگیری هزینه‌ها" to ("تسجيل المصروفات ومتابعتها" to "Expense Tracking"),
    "قراردادهای پیمانکاران" to ("عقود المقاولين" to "Contractor Contracts"),
    "نمای کلی" to ("نظرة عامة" to "Overview")
    "توجه: این تغییر، فهرست پروژه‌ها و انتخاب پروژه را ذخیره می‌کند؛ اتصال کامل تمام اسناد و ماژول‌ها به شناسه مستقل هر پروژه مرحله بعدی است." to ("ملاحظة: يحفظ هذا التغيير قائمة المشاريع والاختيار؛ وسيتم ربط جميع المستندات والوحدات بمعرّف مستقل لكل مشروع في مرحلة لاحقة." to "Note: This saves the project list and selection; linking all documents and modules to unique project IDs is a later step."),
    "قراردادهای ذخیره‌شده (" to ("العقود المحفوظة (" to "Saved contracts ("),
    "شماره: " to ("الرقم: " to "Number: "),
    "مبلغ: " to ("المبلغ: " to "Amount: "),
    "نسخه ۲۵ | مبنای فرم: قرارداد عمومی پیمانکاری با توجه به چارچوب حقوقی ایران" to ("الإصدار ٢٥ | نموذج عقد مقاولة عام وفق الإطار القانوني الإيراني" to "Version 25 | General contractor agreement template based on Iran's legal framework"),
    "این فرم نمونه است و جایگزین بررسی و تنظیم حقوقی قرارداد متناسب با پروژه، قوانین کار، بیمه و مالیات نیست." to ("هذا نموذج استرشادي ولا يغني عن المراجعة والصياغة القانونية للعقد وفق المشروع وقوانين العمل والتأمين والضرائب." to "This is a sample form, not a substitute for legal review tailored to the project, labor, insurance and tax rules."),
    "Generated: " to ("تاريخ الإنشاء: " to "Generated: "),
    "Total expenses: " to ("إجمالي المصروفات: " to "Total expenses: "),
    "این نسخه فقط ثبت پیش‌نویس و مشاهده اطلاعات محلی را انجام می‌دهد. پرداخت، تأیید مالی، امضای قرارداد و حذف سوابق تا اتصال هویت معتبر، تأیید سروری و ثبت ممیزی غیرفعال است." to ("تتيح هذه النسخة تسجيل المسودات وعرض البيانات المحلية فقط. تظل المدفوعات والاعتمادات المالية وتوقيع العقود وحذف السجلات معطلة حتى ربط هوية موثوقة واعتماد الخادم وسجل التدقيق." to "This version only records drafts and displays local data. Payments, financial approvals, contract signing and record deletion remain disabled until trusted identity, server approval and audit logging are connected."),
    "قرارداد: " to ("العقد: " to "Contract: "),
    "جمع پرداخت‌های این پروژه: " to ("إجمالي مدفوعات هذا المشروع: " to "Total payments for this project: "),
    "ثبت‌کننده: " to ("المسجل: " to "Submitted by: "),
    "شرح: " to ("الوصف: " to "Description: "),
    "وضعیت: " to ("الحالة: " to "Status: "),
    "تأیید یا رد نهایی این درخواست فقط پس از احراز هویت حسابدار و مدیر در سرور امکان‌پذیر است." to ("لا يمكن اعتماد هذا الطلب نهائياً أو رفضه إلا بعد التحقق من هوية المحاسب والمدير عبر الخادم." to "Final approval or rejection is only possible after accountant and manager identities are verified by the server."),
    "جمع هزینه‌های تأیید نهایی: " to ("إجمالي المصروفات المعتمدة نهائياً: " to "Total finally approved expenses: "),
    "این بخش اطلاعات را روی همین گوشی نگه می‌دارد. همگام‌سازی چند گوشی و حساب‌های کاربری نیازمند سرور امن است." to ("يحتفظ هذا القسم بالبيانات على هذا الهاتف فقط. تتطلب المزامنة بين عدة هواتف وحسابات مستخدمين خادماً آمناً." to "This section stores data on this phone only. Multi-device and multi-user sync requires a secure server."),
    "شماره " to ("الرقم " to "Number "),
    "پروژه‌های ثبت‌شده: " to ("المشاريع المسجلة: " to "Registered projects: "),
    "بودجه: " to ("الميزانية: " to "Budget: "),
    "کارمندان: " to ("الموظفون: " to "Employees: "),
    "تماس: " to ("الهاتف: " to "Contact: "),
    "تاریخ امروز: " to ("تاريخ اليوم: " to "Today's date: "),
    "چک‌های ثبت‌شده: " to ("الشيكات المسجلة: " to "Registered checks: "),
    "ماه محاسبه: " to ("شهر الحساب: " to "Calculation month: "),
    "روز کارکرد: " to ("أيام العمل: " to "Days worked: "),
    "دستمزد پایه: " to ("الأجر الأساسي: " to "Base pay: "),
    "اضافه‌کاری برآوردی: " to ("العمل الإضافي التقديري: " to "Estimated overtime: "),
    "جمع: " to ("الإجمالي: " to "Total: "),
    "این محاسبه برآورد اولیه است؛ کسورات بیمه و مالیات، تعطیل‌کاری، مرخصی، غیبت و قواعد خاص قانون کار هنوز لحاظ نشده‌اند." to ("هذا تقدير أولي؛ لم تُحتسب بعد استقطاعات التأمين والضرائب والعمل في العطل والإجازات والغياب وأحكام قانون العمل الخاصة." to "This is an initial estimate; insurance and tax deductions, holiday work, leave, absences and specific labor-law rules are not yet included."),
    "شهر مبنای قیمت: " to ("المدينة المرجعية للأسعار: " to "Pricing city: "),
    "سطح اشغال: " to ("نسبة الإشغال: " to "Site coverage: "),
    "زیربنای روی زمین: " to ("المساحة فوق الأرض: " to "Above-ground area: "),
    "زیربنای زیرزمین: " to ("مساحة الطوابق السفلية: " to "Basement area: "),
    "مجموع زیربنا: " to ("إجمالي المساحة المبنية: " to "Total built-up area: "),
    "ارتفاع تقریبی روی زمین: " to ("الارتفاع التقريبي فوق الأرض: " to "Approx. above-ground height: "),
    "قیمت واحد به تومان است. قیمت خودکار از نشانی منبع JSON دریافت می‌شود؛ قیمت دستی هر قلم اولویت دارد و با به‌روزرسانی خودکار بازنویسی نمی‌شود." to ("الأسعار بوحدة التومان. يتم جلب السعر التلقائي من مصدر JSON؛ ويظل السعر اليدوي لكل بند ذا أولوية ولا يُستبدل عند التحديث التلقائي." to "Unit prices are in toman. Automatic prices come from the JSON source; manual item prices take priority and are not overwritten by automatic updates."),
    "قالب منبع: {\"city\":\"شیراز\",\"currency\":\"IRR\",\"updatedAt\":\"2026-12-21T10:00:00Z\",\"prices\":{\"concrete\":4500000,\"rebar\":42000}}" to ("صيغة المصدر: {\"city\":\"Shiraz\",\"currency\":\"IRR\",\"updatedAt\":\"2026-12-21T10:00:00Z\",\"prices\":{\"concrete\":4500000,\"rebar\":42000}}" to "Source format: {\"city\":\"Shiraz\",\"currency\":\"IRR\",\"updatedAt\":\"2026-12-21T10:00:00Z\",\"prices\":{\"concrete\":4500000,\"rebar\":42000}}"),
    "آخرین به‌روزرسانی: " to ("آخر تحديث: " to "Last updated: "),
    "قیمت واحد (" to ("سعر الوحدة (" to "Unit price ("),
    "مقدار برآوردی: " to ("الكمية المقدرة: " to "Estimated quantity: "),
    "هزینه: " to ("التكلفة: " to "Cost: "),
    "وزن در پیشرفت کل: " to ("الوزن في التقدم الإجمالي: " to "Weight in overall progress: "),
    "بسم الله الرحمن الرحیم" to ("بسم الله الرحمن الرحيم" to "In the name of God, the Most Compassionate, the Most Merciful"),
    "نسخه ۲۵  |  گروه فنی و مهندسی رایکا با کمک ChatGPT" to ("الإصدار ٢٥ | مجموعة رايكا الفنية والهندسية بمساعدة ChatGPT" to "Version 25 | Raika Technical & Engineering Group with ChatGPT"),
    "SAZEHBAN - Project Expense Report" to ("سازه‌بان - تقرير مصروفات المشروع" to "SAZEHBAN - Project Expense Report"),
    "Project: $project" to ("المشروع: $project" to "Project: $project"),
    "No." to ("رقم" to "No."),
    "Description" to ("الوصف" to "Description"),
    "Amount (Toman)" to ("المبلغ (تومان)" to "Amount (Toman)")
    "پروژه فعال: $project" to ("المشروع النشط: $project" to "Active project: $project"),
    "پروژه فعال: $activeProject" to ("المشروع النشط: $activeProject" to "Active project: $activeProject"),
    "فهرست پروژه‌های ذخیره‌شده (${projects.size})" to ("قائمة المشاريع المحفوظة (${projects.size})" to "Saved projects (${projects.size})"),
    "فعال" to ("نشط" to "Active"),
    "انتخاب" to ("اختيار" to "Select"),
    "انتخاب شد" to ("تم الاختيار" to "Selected"),
    "ثبت پرداخت" to ("تسجيل دفعة" to "Record payment"),
    "تسویه شده" to ("تمت التسوية" to "Settled"),
    "در انتظار تسویه" to ("بانتظار التسوية" to "Pending settlement"),
    "بازگردانی" to ("إلغاء التسوية" to "Undo settlement"),
    "مبنای قیمت: دستی؛ به‌روزرسانی خودکار این قلم را تغییر نمی‌دهد." to ("مصدر السعر: يدوي؛ لن يغيّر التحديث التلقائي هذا البند." to "Price source: manual; automatic updates will not change this item."),
    "مبنای قیمت: منبع خودکار؛ در صورت دریافت قیمت جدید جایگزین می‌شود." to ("مصدر السعر: تلقائي؛ سيتم استبداله عند استلام سعر جديد." to "Price source: automatic; replaced when a new price is received."),
    "این نسخه هنوز متره دقیق تیرچه و فوم، لیستوفر میلگرد، آجر بر اساس سطح واقعی دیوار، سنگ نما و پنجره بر اساس ابعاد نقشه، و ریزمتره برق و مکانیک را انجام نمی‌دهد. برای آن‌ها نقشه معماری، سازه و تأسیسات لازم است. قیمت زنده نیز به شهر و منبع معتبر قیمت نیاز دارد." to ("لا تنفذ هذه النسخة بعد حصرًا دقيقًا للأعصاب والبلوكات وقائمة قص الحديد والطوب وفق المساحة الفعلية للجدران والحجر والواجهات والنوافذ وفق المخططات، ولا تفصيلاً دقيقاً للكهرباء والميكانيكا. تتطلب هذه الأعمال المخططات المعمارية والإنشائية ومخططات الخدمات. كما تتطلب الأسعار الحية مدينة ومصدراً موثوقاً." to "This version does not yet provide detailed joist and block takeoffs, rebar schedules, brick quantities from actual wall areas, facade stone and window quantities from drawings, or detailed electrical and mechanical takeoffs. These require architectural, structural and MEP drawings. Live prices also require a city and a reliable pricing source."),
    "وَأَحَلَّ اللَّهُ الْبَيْعَ وَحَرَّمَ الرِّبَا  |  بقره، ۲۷۵" to ("وَأَحَلَّ اللَّهُ الْبَيْعَ وَحَرَّمَ الرِّبَا | البقرة، ٢٧٥" to "God has permitted trade and forbidden usury | Al-Baqarah 2:275")
)

@Composable
@ReadOnlyComposable
fun tr(persian: String): String {
    val language = LocalSazehbanLanguage.current
    if (language == SazehbanLanguage.PERSIAN) return persian
    val translated = translations[persian] ?: return persian
    return if (language == SazehbanLanguage.ARABIC) translated.first else translated.second
}
