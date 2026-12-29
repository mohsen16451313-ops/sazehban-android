package ir.sazehban.app

import android.content.Context
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private data class TeamMember(val id:String,val name:String,val phone:String,val department:String,val role:String,val permissions:Set<String>,val testRecord:Boolean,val active:Boolean)
class ProjectTeamActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);val project=intent.getStringExtra("project_name").orEmpty().trim();setContent { SazehbanTheme {ProjectTeamScreen(project)}}}
}
private fun teamKey(project:String)="team_members_project_"+Base64.encodeToString(project.toByteArray(Charsets.UTF_8),Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
private fun teamOpsEmployeeId(teamId:String):Long {
 val raw=java.util.UUID.nameUUIDFromBytes(teamId.toByteArray(Charsets.UTF_8)).mostSignificantBits and Long.MAX_VALUE
 return if(raw==0L) 1L else raw
}

/** Keep the team directory and the workshop employee/payroll register on one project-scoped identity. */
private fun buildOperationsEmployeeSnapshot(prefs:android.content.SharedPreferences,project:String,members:List<TeamMember>):Pair<String,String> {
 val key=teamKey(project)
 val array=runCatching{JSONArray(prefs.getString("ops_employees_project_"+key.substringAfter("team_members_project_"),"[]")?:"[]")}.getOrElse{JSONArray()}
 val linkedIds=members.map{it.id}.toSet()
 members.forEach { member ->
  val stableId=teamOpsEmployeeId(member.id)
  var index=-1
  for(i in 0 until array.length()) {
   val row=array.optJSONObject(i)?:continue
   if(row.optString("teamMemberId")==member.id || row.optLong("id",-1L)==stableId ||
      (member.phone.isNotBlank() && row.optString("phone")==member.phone && row.optString("name").equals(member.name,true))) { index=i;break }
  }
  val row=if(index>=0) array.optJSONObject(index)!! else JSONObject()
  row.put("id",if(index>=0) row.optLong("id",stableId) else stableId)
   .put("teamMemberId",member.id).put("name",member.name).put("phone",member.phone)
   .put("role",member.role).put("project",project).put("active",member.active)
   .put("department",member.department).put("testRecord",member.testRecord)
   .put("permissions",JSONArray(member.permissions.toList()))
  if(index>=0) array.put(index,row) else {
   row.put("payType","ماهانه").put("basePay",0L).put("expectedDays",26)
    .put("dailyHours",8).put("overtimeFactor",1.4)
   array.put(row)
  }
 }
 for(i in 0 until array.length()) {
  val row=array.optJSONObject(i)?:continue
  val id=row.optString("teamMemberId")
  if(id.isNotBlank() && id !in linkedIds) row.put("active",false)
 }
 val operationsKey="ops_employees_project_"+key.substringAfter("team_members_project_")
 return operationsKey to array.toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ProjectTeamScreen(project:String){
 val context=androidx.compose.ui.platform.LocalContext.current
 val prefs=remember{context.getSharedPreferences("sazehban_data",Context.MODE_PRIVATE)}
 val members=remember(project){mutableStateListOf<TeamMember>().apply{runCatching{val a=JSONArray(prefs.getString(teamKey(project),"[]")?:"[]");for(i in 0 until a.length()){val o=a.getJSONObject(i);val p=o.optJSONArray("permissions")?:JSONArray();add(TeamMember(o.optString("id"),o.optString("name"),o.optString("phone"),o.optString("department"),o.optString("role"),(0 until p.length()).map{p.optString(it)}.toSet(),o.optBoolean("testRecord"),o.optBoolean("active",true)))}}}}
 var notice by remember{mutableStateOf("")}
 fun persist():Boolean{
  val a=JSONArray()
  members.forEach{m->val p=JSONArray();m.permissions.forEach{p.put(it)};a.put(JSONObject().put("id",m.id).put("name",m.name).put("phone",m.phone).put("department",m.department).put("role",m.role).put("permissions",p).put("testRecord",m.testRecord).put("active",m.active))}
  val operationsSnapshot=buildOperationsEmployeeSnapshot(prefs,project,members.toList())
  val saved=prefs.edit().putString(teamKey(project),a.toString())
   .putString(operationsSnapshot.first,operationsSnapshot.second).commit()
  if(!saved){notice="ذخیره یکپارچه فهرست کارکنان و مرکز عملیات ناموفق بود؛ هیچ‌کدام از تغییرات ثبت‌شده تأیید نمی‌شود. فضای ذخیره‌سازی دستگاه را بررسی کنید.";return false}
  val k="team_audit_"+teamKey(project);val log=JSONArray(prefs.getString(k,"[]")?:"[]");log.put(JSONObject().put("at",System.currentTimeMillis()).put("action","team_changed").put("count",members.size));while(log.length()>300)log.remove(0);prefs.edit().putString(k,log.toString()).apply()
  return true
 }
 var name by remember{mutableStateOf("")};var phone by remember{mutableStateOf("")};var department by remember{mutableStateOf("مدیریت پروژه")};var role by remember{mutableStateOf("کارمند")};var testRecord by remember{mutableStateOf(false)};var pendingDeleteId by remember{mutableStateOf<String?>(null)};var editingMemberId by remember{mutableStateOf<String?>(null)};var selectedPermissions by remember{mutableStateOf(setOf("مشاهده پروژه"))};var confirmClean by remember{mutableStateOf(false)};var teamSearch by remember{mutableStateOf("")};var showTeamAdvanced by remember{mutableStateOf(false)}
 val departments=listOf("مدیریت پروژه","دفتر فنی و مهندسی","حسابداری و مالی","خرید و تدارکات","انبار","کارگاه و اجرا","ایمنی و HSE","کنترل کیفیت","منابع انسانی")
 val roles=listOf("مدیر پروژه","معاون مدیر پروژه","حسابدار","مهندس ناظر","مهندس اجرا","مسئول خرید","انباردار","مسئول HSE","سرپرست کارگاه","استادکار","کارمند")
 val permissions=listOf("مشاهده پروژه","ثبت اطلاعات","ویرایش اطلاعات","ثبت هزینه","مشاهده مالی","تأیید هزینه","مدیریت خرید","مدیریت اسناد","گزارش‌گیری","مدیریت کارکنان","حذف اطلاعات")
 if(pendingDeleteId!=null)AlertDialog(onDismissRequest={pendingDeleteId=null},title={Text("حذف کارمند")},text={Text("این کارمند از فهرست همین پروژه حذف می‌شود. ادامه می‌دهید؟")},confirmButton={TextButton(onClick={val id=pendingDeleteId;val before=members.toList();members.removeAll{it.id==id};if(persist())notice="کارمند حذف شد." else {members.clear();members.addAll(before)};pendingDeleteId=null}){Text("حذف")}},dismissButton={TextButton(onClick={pendingDeleteId=null}){Text("انصراف")}})
 if(confirmClean)AlertDialog(onDismissRequest={confirmClean=false},title={Text("حذف ثبت‌های آزمایشی")},text={Text("فقط کارکنانی حذف می‌شوند که هنگام ثبت، آزمایشی علامت‌گذاری شده‌اند.")},confirmButton={TextButton(onClick={val before=members.toList();members.removeAll{it.testRecord};if(persist())notice="ثبت‌های آزمایشی حذف شدند." else {members.clear();members.addAll(before)};confirmClean=false}){Text("حذف آزمایشی‌ها")}},dismissButton={TextButton(onClick={confirmClean=false}){Text("انصراف")}})
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
  Text("مدیریت تیم پروژه",style=MaterialTheme.typography.headlineSmall)
  Text("پروژه: ${project.ifBlank{"انتخاب نشده"}}",style=MaterialTheme.typography.titleMedium)
  Text("این فهرست محلی و مخصوص همین پروژه است. احراز هویت سازمانی و همگام‌سازی چنددستگاهی هنوز به سرور متصل نیست؛ بنابراین این گزینه‌ها فعلاً تنظیم دسترسی داخلی‌اند، نه امنیت حساب کاربری واقعی.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
  OutlinedTextField(name,{name=it},label={Text("نام و نام خانوادگی")},modifier=Modifier.fillMaxWidth())
  OutlinedButton(onClick={showTeamAdvanced=!showTeamAdvanced},modifier=Modifier.fillMaxWidth()){Text(if(showTeamAdvanced)"بستن تنظیمات تکمیلی" else "اطلاعات تماس و دسترسی‌ها · اختیاری")}
  var deptOpen by remember{mutableStateOf(false)}
  ExposedDropdownMenuBox(expanded=deptOpen,onExpandedChange={deptOpen=!deptOpen}){OutlinedTextField(department,{},readOnly=true,label={Text("واحد سازمانی")},modifier=Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth());ExposedDropdownMenu(expanded=deptOpen,onDismissRequest={deptOpen=false}){departments.forEach{DropdownMenuItem(text={Text(it)},onClick={department=it;deptOpen=false})}}}
  var roleOpen by remember{mutableStateOf(false)}
  ExposedDropdownMenuBox(expanded=roleOpen,onExpandedChange={roleOpen=!roleOpen}){OutlinedTextField(role,{},readOnly=true,label={Text("سمت")},modifier=Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth());ExposedDropdownMenu(expanded=roleOpen,onDismissRequest={roleOpen=false}){roles.forEach{DropdownMenuItem(text={Text(it)},onClick={role=it;roleOpen=false})}}}
  if(showTeamAdvanced){
      OutlinedTextField(phone,{phone=it},label={Text("شماره تماس اختیاری")},modifier=Modifier.fillMaxWidth())
      Text("دسترسی‌های موردنیاز")
      permissions.forEach{p->Row{Checkbox(checked=p in selectedPermissions,onCheckedChange={v->selectedPermissions=if(v)selectedPermissions+p else selectedPermissions-p});Text(p,modifier=Modifier.padding(top=12.dp))}}
      Row{Checkbox(checked=testRecord,onCheckedChange={testRecord=it});Text("ثبت آزمایشی",modifier=Modifier.padding(top=12.dp))}
    
  }
  Button(onClick={
   if(project.isBlank()||name.isBlank()) notice="نام پروژه و کارمند الزامی است."
   else if(members.any{it.id!=editingMemberId&&it.name.equals(name.trim(),true)&&it.active}) notice="کارمند فعال دیگری با همین نام در این پروژه وجود دارد."
   else {
    val existing=members.indexOfFirst{it.id==editingMemberId}
    val preserveActive=if(existing>=0) members[existing].active else true
    val item=TeamMember(editingMemberId?:java.util.UUID.randomUUID().toString(),name.trim(),phone.trim(),department,role,selectedPermissions,testRecord,preserveActive)
    val before=members.toList()
    if(existing>=0) members[existing]=item else members.add(item)
    if(persist()) { editingMemberId=null;name="";phone="";testRecord=false;selectedPermissions=setOf("مشاهده پروژه");showTeamAdvanced=false;notice="اطلاعات کارمند در پروژه «$project» ذخیره شد." }
    else { members.clear();members.addAll(before) }
   }
  },modifier=Modifier.fillMaxWidth()){Text(if(editingMemberId==null)"افزودن کارمند" else "ذخیره ویرایش کارمند")}
  OutlinedButton(onClick={confirmClean=true},modifier=Modifier.fillMaxWidth()){Text("پاک‌سازی ثبت‌های آزمایشی (${members.count{it.testRecord}})")}
  if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary)
  Text("کارکنان پروژه: ${members.size}",style=MaterialTheme.typography.titleMedium)
  OutlinedTextField(teamSearch,{teamSearch=it},label={Text("جست‌وجوی نام، سمت، واحد یا شماره تماس")},modifier=Modifier.fillMaxWidth(),singleLine=true,trailingIcon={if(teamSearch.isNotBlank()) TextButton(onClick={teamSearch=""}){Text("پاک")}})
val visibleMembers=members.filter{teamSearch.isBlank()||SazehbanSearch.matchesAny(teamSearch,it.name,it.phone,it.department,it.role)}
  Column(verticalArrangement=Arrangement.spacedBy(8.dp)){visibleMembers.forEach{m->Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){Text(m.name,style=MaterialTheme.typography.titleMedium);Text("${m.department} | ${m.role}");if(m.phone.isNotBlank())Text(m.phone);Text("دسترسی: ${m.permissions.joinToString("، ")}",style=MaterialTheme.typography.bodySmall);Text(if(m.testRecord)"آزمایشی" else "واقعی");Row{TextButton(onClick={val i=members.indexOfFirst{it.id==m.id};if(i>=0){val before=members.toList();members[i]=m.copy(active=!m.active);if(!persist()){members.clear();members.addAll(before)}}}){Text(if(m.active)"غیرفعال‌سازی" else "فعال‌سازی")};TextButton(onClick={editingMemberId=m.id;name=m.name;phone=m.phone;department=m.department;role=m.role;selectedPermissions=m.permissions;testRecord=m.testRecord;showTeamAdvanced=true;notice="اطلاعات برای ویرایش بارگذاری شد."}){Text("ویرایش")};TextButton(onClick={pendingDeleteId=m.id}){Text("حذف")}}}}}}
 }
}
