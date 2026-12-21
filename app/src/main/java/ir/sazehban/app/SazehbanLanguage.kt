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
)

@Composable
@ReadOnlyComposable
fun tr(persian: String): String {
    val language = LocalSazehbanLanguage.current
    if (language == SazehbanLanguage.PERSIAN) return persian
    val translated = translations[persian] ?: return persian
    return if (language == SazehbanLanguage.ARABIC) translated.first else translated.second
}
