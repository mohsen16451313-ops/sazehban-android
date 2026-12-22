package ir.sazehban.app

import android.content.Context
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager

private data class OpsProject(val id: Long, val name: String, val address: String, val budget: Long)
private data class OpsEmployee(
    val id: Long, val name: String, val phone: String, val role: String, val project: String,
    val payType: String, val basePay: Long, val expectedDays: Int, val dailyHours: Int, val overtimeFactor: Double,
    val teamMemberId: String? = null, val active: Boolean = true
)
private data class OpsAttendance(val employeeId: Long, val employeeName: String, val date: String, val inAt: Long, val outAt: Long)
private data class OpsCheck(val id: Long, val number: String, val bank: String, val amount: Long, val dueDate: String, val kind: String, val party: String, val settled: Boolean)

private fun opsScopedKey(base: String, project: String): String {
    val encoded = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "${base}_project_$encoded"
}
private fun opsTeamEmployeeId(teamId:String):Long {
    val raw=java.util.UUID.nameUUIDFromBytes(teamId.toByteArray(Charsets.UTF_8)).mostSignificantBits and Long.MAX_VALUE
    return if(raw==0L) 1L else raw
}



private fun opsFormatInput(input: String): String =
    SazehbanFormat.normalizeDigits(input).take(24)

/** Migrate legacy operations amounts from Toman to IRR once; non-financial fields remain unchanged. */
private fun migrateLegacyOperationsAmountsToRial(prefs: android.content.SharedPreferences) {
    if (prefs.getBoolean("operations_amounts_toman_to_rial_v1", false)) return
    val edit = prefs.edit()
    prefs.all.forEach { (key, value) ->
        val raw = value as? String ?: return@forEach
        val numericField = when {
            key == "ops_projects" -> "budget"
            key == "ops_employees" || key.startsWith("ops_employees_project_") -> "basePay"
            key == "ops_checks" || key.startsWith("ops_checks_project_") -> "amount"
            else -> null
        } ?: return@forEach
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val old = item.optLong(numericField, -1L)
                if (old >= 0L) item.put(numericField, Math.multiplyExact(old, 10L))
            }
            edit.putString(key, array.toString())
        }
    }
    edit.putBoolean("operations_amounts_toman_to_rial_v1", true).apply()
}

private fun opsToday(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
private fun opsMoney(s: String): Long = SazehbanFormat.parseRial(s) ?: 0L
private fun opsMoneyOrNull(s: String): Long? = SazehbanFormat.parseRial(s)
private fun opsFormat(n: Long): String = String.format(Locale.US, "%,d", n)

class OperationsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val reminder = PeriodicWorkRequestBuilder<CheckReminderWorker>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("sazehban_check_reminders", ExistingPeriodicWorkPolicy.KEEP, reminder)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 501)
        }
        val language = SazehbanLanguage.load(this)
        val selectedProject = intent.getStringExtra("project_name")
            ?.takeIf { it.isNotBlank() }
            ?: getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .getString("project_name", "پروژه نمونه")
        setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalSazehbanLanguage provides language,
                    LocalLayoutDirection provides if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) { OperationsCenter(this, selectedProject ?: "پروژه نمونه") }
            }
        }
    }
}

@Composable
private fun OperationsCenter(context: Context, selectedProject: String) {
    val prefs = remember { context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE) }
    migrateLegacyOperationsAmountsToRial(prefs)
    val activeProject = remember(selectedProject) { selectedProject.trim().ifBlank { "پروژه نمونه" } }
    val legacyOwner = remember { prefs.getString("ops_legacy_owner", null) ?: activeProject.also { prefs.edit().putString("ops_legacy_owner", it).apply() } }
    val projects = remember { mutableStateListOf<OpsProject>().apply {
        try { val a=JSONArray(prefs.getString("ops_projects","[]") ?: "[]"); for(i in 0 until a.length()){val o=a.getJSONObject(i);add(OpsProject(o.optLong("id"),o.optString("name"),o.optString("address"),o.optLong("budget")))}} catch(_:Exception){clear()}
    } }
    val employees = remember(activeProject) { mutableStateListOf<OpsEmployee>().apply {
        try {
            val a=JSONArray(prefs.getString(opsScopedKey("ops_employees", activeProject), if (legacyOwner == activeProject) prefs.getString("ops_employees", "[]") else "[]") ?: "[]")
            for(i in 0 until a.length()) {
                val o=a.getJSONObject(i)
                add(OpsEmployee(o.optLong("id"),o.optString("name"),o.optString("phone"),o.optString("role"),o.optString("project"),o.optString("payType","ماهانه"),o.optLong("basePay"),o.optInt("expectedDays",26),o.optInt("dailyHours",8),o.optDouble("overtimeFactor",1.4),o.optString("teamMemberId").takeIf{it.isNotBlank()},o.optBoolean("active",true)))
            }
        } catch(_:Exception) { clear() }
        // Import employees previously registered in the project-team screen.
        try {
            val team=JSONArray(prefs.getString(opsScopedKey("team_members",activeProject),"[]")?:"[]")
            for(i in 0 until team.length()) {
                val row=team.optJSONObject(i)?:continue
                val teamId=row.optString("id").takeIf{it.isNotBlank()}?:continue
                val stableId=opsTeamEmployeeId(teamId)
                val existing=indexOfFirst{it.teamMemberId==teamId || it.id==stableId || (row.optString("phone").isNotBlank() && it.phone==row.optString("phone") && it.name.equals(row.optString("name"),true))}
                val item=if(existing>=0) {
                    val old=this[existing]
                    old.copy(name=row.optString("name",old.name),phone=row.optString("phone",old.phone),role=row.optString("role",old.role),project=activeProject,teamMemberId=teamId,active=row.optBoolean("active",true))
                } else {
                    OpsEmployee(stableId,row.optString("name"),row.optString("phone"),row.optString("role"),activeProject,"ماهانه",0L,26,8,1.4,teamId,row.optBoolean("active",true))
                }
                if(existing>=0) this[existing]=item else add(item)
            }
        } catch(_:Exception) { }
    } }
    val attendance = remember { mutableStateListOf<OpsAttendance>().apply {
        try { val a=JSONArray(prefs.getString(opsScopedKey("ops_attendance", activeProject), if (legacyOwner == activeProject) prefs.getString("ops_attendance", "[]") else "[]") ?: "[]"); for(i in 0 until a.length()){val o=a.getJSONObject(i);add(OpsAttendance(o.optLong("employeeId"),o.optString("employeeName"),o.optString("date"),o.optLong("inAt"),o.optLong("outAt")))}} catch(_:Exception){clear()}
    } }
    val checks = remember { mutableStateListOf<OpsCheck>().apply {
        try { val a=JSONArray(prefs.getString(opsScopedKey("ops_checks", activeProject), if (legacyOwner == activeProject) prefs.getString("ops_checks", "[]") else "[]") ?: "[]"); for(i in 0 until a.length()){val o=a.getJSONObject(i);add(OpsCheck(o.optLong("id"),o.optString("number"),o.optString("bank"),o.optLong("amount"),o.optString("dueDate"),o.optString("kind"),o.optString("party"),o.optBoolean("settled")))}} catch(_:Exception){clear()}
    } }
    fun saveProjects(){val a=JSONArray();projects.forEach{a.put(JSONObject().put("id",it.id).put("name",it.name).put("address",it.address).put("budget",it.budget))};prefs.edit().putString("ops_projects",a.toString()).apply()}
    fun saveEmployees(){
        for(i in employees.indices) {
            if(employees[i].teamMemberId.isNullOrBlank()) employees[i]=employees[i].copy(teamMemberId=java.util.UUID.randomUUID().toString())
        }
        val a=JSONArray()
        employees.forEach{e->a.put(JSONObject().put("id",e.id).put("name",e.name).put("phone",e.phone).put("role",e.role).put("project",e.project).put("payType",e.payType).put("basePay",e.basePay).put("expectedDays",e.expectedDays).put("dailyHours",e.dailyHours).put("overtimeFactor",e.overtimeFactor).put("teamMemberId",e.teamMemberId).put("active",e.active))}
        val opsKey=opsScopedKey("ops_employees",activeProject)
        if(!prefs.edit().putString(opsKey,a.toString()).commit()) return
        // Mirror the same identities into the access/team directory without overwriting existing permissions.
        val teamKey=opsScopedKey("team_members",activeProject)
        val team=runCatching{JSONArray(prefs.getString(teamKey,"[]")?:"[]")}.getOrElse{JSONArray()}
        val activeTeamIds=employees.mapNotNull{it.teamMemberId}.toSet()
        employees.forEach { e ->
            val teamId=e.teamMemberId ?: return@forEach
            var index=-1
            for(i in 0 until team.length()) if(team.optJSONObject(i)?.optString("id")==teamId){index=i;break}
            val row=if(index>=0) team.optJSONObject(index)!! else JSONObject()
            row.put("id",teamId).put("name",e.name).put("phone",e.phone).put("role",e.role)
                .put("active",e.active).put("opsEmployeeId",e.id)
            if(index<0) row.put("department","کارگاه و اجرا").put("permissions",JSONArray().put("مشاهده پروژه")).put("testRecord",false)
            if(index>=0) team.put(index,row) else team.put(row)
        }
        for(i in 0 until team.length()) {
            val row=team.optJSONObject(i)?:continue
            val id=row.optString("id")
            if(id.isNotBlank() && id !in activeTeamIds) row.put("active",false)
        }
        prefs.edit().putString(teamKey,team.toString()).commit()
    }
    fun saveAttendance(){val a=JSONArray();attendance.forEach{a.put(JSONObject().put("employeeId",it.employeeId).put("employeeName",it.employeeName).put("date",it.date).put("inAt",it.inAt).put("outAt",it.outAt))};prefs.edit().putString(opsScopedKey("ops_attendance", activeProject),a.toString()).apply()}
    fun saveChecks(){val a=JSONArray();checks.forEach{a.put(JSONObject().put("id",it.id).put("number",it.number).put("bank",it.bank).put("amount",it.amount).put("dueDate",it.dueDate).put("kind",it.kind).put("party",it.party).put("settled",it.settled))};prefs.edit().putString(opsScopedKey("ops_checks", activeProject),a.toString()).apply()}

    var tab by remember { mutableIntStateOf(0) }
    var pName by remember { mutableStateOf("") }; var pAddress by remember { mutableStateOf("") }; var pBudget by remember { mutableStateOf("") }
    var eName by remember { mutableStateOf("") }; var ePhone by remember { mutableStateOf("") }; var eRole by remember { mutableStateOf("") }; var eProject by remember { mutableStateOf("") }
    var payType by remember { mutableStateOf("ماهانه") }; var basePay by remember { mutableStateOf("") }; var expectedDays by remember { mutableStateOf("26") }; var dailyHours by remember { mutableStateOf("8") }; var overtimeFactor by remember { mutableStateOf("1.4") }
    var attendanceName by remember { mutableStateOf("") }
    var cNumber by remember { mutableStateOf("") }; var cBank by remember { mutableStateOf("") }; var cAmount by remember { mutableStateOf("") }; var cDate by remember { mutableStateOf("") }; var cKind by remember { mutableStateOf("پرداختی") }; var cParty by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var opsSearch by remember(activeProject) { mutableStateOf("") }
    var appliedOpsSearch by remember(activeProject) { mutableStateOf("") }
    var editingEmployeeId by remember(activeProject) { mutableStateOf<Long?>(null) }
    val filteredProjects=projects.filter{SazehbanSearch.matchesAny(appliedOpsSearch,it.name,it.address,it.budget.toString())}
    val filteredEmployees=employees.filter{SazehbanSearch.matchesAny(appliedOpsSearch,it.name,it.phone,it.role,it.project,it.basePay.toString())}
    val filteredAttendance=attendance.filter{SazehbanSearch.matchesAny(appliedOpsSearch,it.employeeName,it.date)}
    val filteredChecks=checks.filter{SazehbanSearch.matchesAny(appliedOpsSearch,it.number,it.bank,it.amount.toString(),it.dueDate,it.kind,it.party)}
    val today=opsToday(); val month=SimpleDateFormat("yyyy-MM",Locale.US).format(Date())
    val dueSoon=checks.filter{c->!c.settled && runCatching{val due=SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(c.dueDate)?.time ?: Long.MAX_VALUE;val now=SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(today)?.time ?: System.currentTimeMillis();due>=now && due-now<=259200000L}.getOrDefault(false)}

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(tr("مرکز عملیات سازه‌بان"),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
        Text(tr("پروژه فعال: $activeProject"), fontWeight=FontWeight.SemiBold, color=MaterialTheme.colorScheme.primary)
        Button(onClick={context.startActivity(android.content.Intent(context, BuildingEstimatorActivity::class.java))},modifier=Modifier.fillMaxWidth()) { Text(tr("متره، برآورد مصالح و پیشرفت پروژه")) }
        Text(tr("این بخش اطلاعات را روی همین گوشی نگه می‌دارد. همگام‌سازی چند گوشی و حساب‌های کاربری نیازمند سرور امن است."),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(tr("پروژه فعال و محل ثبت سوابق: $activeProject"),style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
        if(dueSoon.isNotEmpty()) Card(colors=CardDefaults.cardColors(containerColor=Color(0xFFFFF0D5))){Column(Modifier.padding(12.dp)){Text(tr("هشدار: چک نزدیک سررسید"),fontWeight=FontWeight.Bold,color=Color(0xFF8A4B00));dueSoon.forEach{Text(tr("شماره ")+it.number+" | "+it.dueDate+" | "+opsFormat(it.amount)+" ریال")}}}
        ScrollableTabRow(selectedTabIndex=tab){listOf("پروژه‌ها","کارمندان","حضور و غیاب","چک‌ها","حقوق").forEachIndexed{i,label->Tab(selected=tab==i,onClick={tab=i},text={Text(tr(label))})}}
        OutlinedTextField(opsSearch,{opsSearch=it},label={Text(tr("جست‌وجوی سراسری: پروژه، کارمند، حضور، چک، مبلغ، تاریخ و طرف حساب"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp), modifier=Modifier.fillMaxWidth()) {
            Button(onClick={appliedOpsSearch=opsSearch.trim();notice=if(appliedOpsSearch.isBlank())"فیلتر جست‌وجو پاک شد؛ همه موارد نمایش داده می‌شوند." else "جست‌وجو تأیید و اجرا شد."},modifier=Modifier.weight(1f)){Text(tr("تأیید و اجرای جست‌وجو"))}
            OutlinedButton(onClick={opsSearch="";appliedOpsSearch="";notice="جست‌وجو پاک شد."}){Text(tr("پاک‌کردن"))}
        }
        if(appliedOpsSearch.isNotBlank()) Text(tr("فیلتر فعال: $appliedOpsSearch"),style=MaterialTheme.typography.bodySmall)
        when(tab){
            0->{
                Text(tr("افزودن پروژه"),fontWeight=FontWeight.Bold)
                OutlinedTextField(pName,{pName=it},label={Text(tr("نام پروژه"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(pAddress,{pAddress=it},label={Text(tr("نشانی"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(pBudget,{pBudget=opsFormatInput(it)},label={Text(tr("بودجه به ریال"))},modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    val parsedBudget=if(pBudget.isBlank()) 0L else opsMoneyOrNull(pBudget)
                    if(pName.isBlank()) notice="نام پروژه را وارد کنید."
                    else if(parsedBudget==null || parsedBudget<0L) notice="بودجه باید عدد معتبر و غیرمنفی باشد؛ ورودی نامعتبر به صفر تبدیل نمی‌شود."
                    else{projects.add(OpsProject(System.currentTimeMillis(),pName.trim(),pAddress.trim(),parsedBudget));saveProjects();pName="";pAddress="";pBudget="";notice="پروژه ذخیره شد."}
                },modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره پروژه"))}
                Text(tr("پروژه‌های ثبت‌شده: ")+projects.size,fontWeight=FontWeight.Bold)
                filteredProjects.forEach{p->Card{Column(Modifier.fillMaxWidth().padding(12.dp)){Text(p.name,fontWeight=FontWeight.Bold);Text(p.address);Text(tr("بودجه: ")+opsFormat(p.budget)+" ریال");TextButton(onClick={projects.remove(p);saveProjects();notice="پروژه حذف شد."}){Text(tr("حذف"))}}}}
            }
            1->{
                Text(tr("ثبت کارمند و مبنای قرارداد دستمزد"),fontWeight=FontWeight.Bold)
                OutlinedTextField(eName,{eName=it},label={Text(tr("نام و نام خانوادگی"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(ePhone,{ePhone=it},label={Text(tr("شماره تماس"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(eRole,{eRole=it},label={Text(tr("سمت / تخصص"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(value=activeProject,onValueChange={},readOnly=true,label={Text(tr("پروژه محل خدمت؛ از پروژه فعال تعیین می‌شود"))},modifier=Modifier.fillMaxWidth())
                Text(tr("نوع قرارداد پرداخت"))
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("ماهانه","روزانه","ساعتی").forEach{FilterChip(selected=payType==it,onClick={payType=it},label={Text(tr(it))})}}
                OutlinedTextField(basePay,{basePay=opsFormatInput(it)},label={Text(tr("مبلغ پایه قرارداد به ریال"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(expectedDays,{expectedDays=it},label={Text(tr("روز کاری ماهانه"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(dailyHours,{dailyHours=it},label={Text(tr("ساعت موظفی روزانه"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(overtimeFactor,{overtimeFactor=it},label={Text(tr("ضریب اضافه‌کاری توافق‌شده"))},modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    val wage=opsMoneyOrNull(basePay)
                    val days=SazehbanFormat.parseRial(expectedDays)
                    val hours=SazehbanFormat.parseRial(dailyHours)
                    val factor=SazehbanFormat.parseDecimal(overtimeFactor,3)?.toDouble()?.takeIf{it.isFinite()}
                    if(eName.isBlank()||wage==null||wage<=0L||days==null||days !in 1L..31L||hours==null||hours !in 1L..24L||factor==null||factor !in 1.0..10.0) {
                        notice="نام، مبلغ معتبر، روز کاری ۱ تا ۳۱، ساعت روزانه ۱ تا ۲۴ و ضریب ۱ تا ۱۰ را دقیق وارد کنید."
                    } else {
                        val existingIndex=employees.indexOfFirst{it.id==editingEmployeeId}
                        val previous=if(existingIndex>=0) employees[existingIndex] else null
                        val item=OpsEmployee(editingEmployeeId ?: System.currentTimeMillis(),eName.trim(),ePhone.trim(),eRole.trim(),activeProject,payType,wage,days.toInt(),hours.toInt(),factor,previous?.teamMemberId,previous?.active?:true)
                        if(existingIndex>=0) employees[existingIndex]=item else employees.add(item)
                        saveEmployees()
                        editingEmployeeId=null;eName="";ePhone="";eRole="";eProject="";basePay="";expectedDays="26";dailyHours="8";overtimeFactor="1.4"
                        notice="اطلاعات کارمند در پروژه «$activeProject» ذخیره شد."
                    }
                },modifier=Modifier.fillMaxWidth()){Text(if(editingEmployeeId==null)tr("ذخیره کارمند") else tr("ذخیره ویرایش کارمند"))}
                Text("کارمندان فعال: ${employees.count{it.active}} | کل سوابق: ${employees.size}",fontWeight=FontWeight.Bold)
                filteredEmployees.forEach{e->Card{Column(Modifier.fillMaxWidth().padding(12.dp)){
                    Text(e.name,fontWeight=FontWeight.Bold);Text(e.role+" | "+e.project);Text(tr(e.payType)+": "+opsFormat(e.basePay)+" ریال")
                    Text(if(e.active) "وضعیت: فعال" else "وضعیت: غیرفعال",color=if(e.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    if(e.basePay<=0L) Text("مبنای حقوق هنوز ثبت نشده است؛ برای محاسبه حقوق، کارمند را ویرایش و مبلغ قرارداد را وارد کنید.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
                    Text(tr("تماس: ")+e.phone)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TextButton(onClick={editingEmployeeId=e.id;eName=e.name;ePhone=e.phone;eRole=e.role;eProject=activeProject;payType=e.payType;basePay=if(e.basePay>0L)e.basePay.toString() else "";expectedDays=e.expectedDays.toString();dailyHours=e.dailyHours.toString();overtimeFactor=e.overtimeFactor.toString();notice="اطلاعات کارمند برای ویرایش بارگذاری شد."}){Text(tr("ویرایش"))}
                        TextButton(onClick={val index=employees.indexOfFirst{it.id==e.id};if(index>=0){employees[index]=e.copy(active=!e.active);saveEmployees();notice=if(e.active)"کارمند غیرفعال شد؛ سوابق حفظ شدند." else "کارمند فعال شد."}}){Text(if(e.active)tr("غیرفعال‌سازی") else tr("فعال‌سازی"))}
                        TextButton(onClick={employees.remove(e);saveEmployees();if(editingEmployeeId==e.id)editingEmployeeId=null;notice="کارمند از فهرست فعال خارج شد؛ سوابق حفظ شدند."}){Text(tr("حذف از فهرست فعال"))}
                    }
                }}}
            }
            2->{
                Text(tr("ثبت ساعت ورود و خروج"),fontWeight=FontWeight.Bold)
                if(employees.none{it.active})Text(tr("ابتدا یک کارمند فعال ثبت کنید."))
                OutlinedTextField(attendanceName,{attendanceName=it},label={Text(tr("نام دقیق کارمند"))},modifier=Modifier.fillMaxWidth())
                Text(tr("تاریخ امروز: ")+today)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(onClick={val e=employees.firstOrNull{it.active && it.name.equals(attendanceName.trim(),true)};if(e==null)notice="کارمند پیدا نشد." else if(attendance.any{it.employeeId==e.id&&it.date==today})notice="ورود امروز قبلاً ثبت شده." else{attendance.add(OpsAttendance(e.id,e.name,today,System.currentTimeMillis(),0L));saveAttendance();notice="ورود ثبت شد."}},modifier=Modifier.weight(1f)){Text(tr("ثبت ورود"))}
                    Button(onClick={val e=employees.firstOrNull{it.name.equals(attendanceName.trim(),true)};val i=attendance.indexOfLast{it.employeeId==e?.id&&it.date==today&&it.outAt==0L};if(i<0)notice="ورود باز پیدا نشد." else{attendance[i]=attendance[i].copy(outAt=System.currentTimeMillis());saveAttendance();notice="خروج ثبت شد."}},modifier=Modifier.weight(1f)){Text(tr("ثبت خروج"))}
                }
                Text(tr("سوابق حضور و غیاب"),fontWeight=FontWeight.Bold)
                filteredAttendance.sortedByDescending{it.inAt}.take(100).forEach{a->val ins=SimpleDateFormat("HH:mm",Locale.US).format(Date(a.inAt));val outs=if(a.outAt==0L)"ثبت نشده" else SimpleDateFormat("HH:mm",Locale.US).format(Date(a.outAt));Card{Column(Modifier.padding(10.dp)){Text(a.employeeName,fontWeight=FontWeight.Bold);Text(a.date+" | ورود "+ins+" | خروج "+outs)}}}
            }
            3->{
                Text(tr("ثبت چک و پیگیری سررسید"),fontWeight=FontWeight.Bold)
                OutlinedTextField(cNumber,{cNumber=it},label={Text(tr("شماره چک"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(cBank,{cBank=it},label={Text(tr("بانک / شعبه"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(cAmount,{cAmount=opsFormatInput(it)},label={Text(tr("مبلغ به ریال"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(cDate,{cDate=it},label={Text(tr("سررسید به شکل YYYY-MM-DD"))},modifier=Modifier.fillMaxWidth())
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("پرداختی","دریافتی").forEach{FilterChip(selected=cKind==it,onClick={cKind=it},label={Text(it)})}}
                OutlinedTextField(cParty,{cParty=it},label={Text(tr("طرف حساب / در وجه"))},modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    val parsedAmount=opsMoneyOrNull(cAmount)
                    val parsedDate=runCatching{SimpleDateFormat("yyyy-MM-dd",Locale.US).apply{isLenient=false}.parse(cDate.trim())}.getOrNull()
                    val validDate=parsedDate!=null && SimpleDateFormat("yyyy-MM-dd",Locale.US).format(parsedDate)==cDate.trim()
                    if(cNumber.isBlank()||cParty.isBlank()||parsedAmount==null||parsedAmount<=0L||!validDate)notice="شماره چک، نام طرف حساب، مبلغ عددی مثبت و تاریخ واقعی معتبر لازم است."
                    else{checks.add(OpsCheck(System.currentTimeMillis(),cNumber.trim(),cBank.trim(),parsedAmount,cDate.trim(),cKind,cParty.trim(),false));saveChecks();cNumber="";cBank="";cAmount="";cDate="";cParty="";notice="چک در پروژه «$activeProject» ذخیره شد."}
                },modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره چک"))}
                Text(tr("چک‌های ثبت‌شده: ")+checks.size,fontWeight=FontWeight.Bold)
                filteredChecks.sortedBy{it.dueDate}.forEach{c->Card{Column(Modifier.fillMaxWidth().padding(12.dp)){Text(tr(c.kind)+" | "+tr("شماره ")+c.number,fontWeight=FontWeight.Bold);Text(c.bank+" | "+c.party);Text(opsFormat(c.amount)+" ریال | سررسید "+c.dueDate);Text(if(c.settled)tr("تسویه شده") else tr("در انتظار تسویه"),color=if(c.settled)Color(0xFF16834A) else Color(0xFFB36A00));Row{TextButton(onClick={val i=checks.indexOf(c);if(i>=0){checks[i]=c.copy(settled=!c.settled);saveChecks()}}){Text(if(c.settled)tr("بازگردانی") else tr("ثبت تسویه"))};TextButton(onClick={checks.remove(c);saveChecks();notice="چک حذف شد."}){Text(tr("حذف"))}}}}}
            }
            4->{
                Text(tr("برآورد دستمزد از قرارداد و کارکرد"),fontWeight=FontWeight.Bold)
                Text(tr("ماه محاسبه: ")+month)
                filteredEmployees.forEach{e->
                    val rows=attendance.filter{it.employeeId==e.id&&it.date.startsWith(month)&&it.outAt>it.inAt}
                    val days=rows.size
                    val hours=rows.sumOf{(it.outAt-it.inAt).toDouble()/3600000.0}
                    val overtime=(hours-e.dailyHours.toDouble()*days).coerceAtLeast(0.0)
                    val base=when(e.payType){"روزانه"->e.basePay*days;"ساعتی"->(e.basePay*hours).toLong();else->(e.basePay*days/e.expectedDays.coerceAtLeast(1)).toLong()}
                    val hourly=when(e.payType){"ساعتی"->e.basePay.toDouble();"روزانه"->e.basePay.toDouble()/e.dailyHours.coerceAtLeast(1);else->e.basePay.toDouble()/(e.expectedDays.coerceAtLeast(1)*e.dailyHours.coerceAtLeast(1))}
                    val extra=(overtime*hourly*e.overtimeFactor).toLong()
                    Card{Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(e.name,fontWeight=FontWeight.Bold);Text(tr("روز کارکرد: ")+days+" | ساعت: "+String.format(Locale.US,"%.1f",hours)+" | اضافه‌کاری: "+String.format(Locale.US,"%.1f",overtime));Text(tr("دستمزد پایه: ")+opsFormat(base)+" ریال");Text(tr("اضافه‌کاری برآوردی: ")+opsFormat(extra)+" ریال");Text(tr("جمع: ")+opsFormat(base+extra)+" ریال",fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)}}
                }
                Text(tr("این محاسبه برآورد اولیه است؛ کسورات بیمه و مالیات، تعطیل‌کاری، مرخصی، غیبت و قواعد خاص قانون کار هنوز لحاظ نشده‌اند."),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold)
    }
}
