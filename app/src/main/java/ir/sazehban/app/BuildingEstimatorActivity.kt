package ir.sazehban.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil

private data class EstItem(val key:String,val title:String,val unit:String,val factor:Double,val note:String)
private val estimateCities = listOf("شیراز","تهران","اصفهان","مشهد","تبریز","کرج","اهواز","قم","کرمان","یزد","رشت","بندرعباس")
private val estItems = listOf(
    EstItem("concrete","بتن آماده","مترمکعب",0.38,"ضریب اولیه؛ نقشه سازه و فونداسیون تعیین‌کننده‌اند."),
    EstItem("rebar","میلگرد","کیلوگرم",45.0,"فقط شاخص اولیه؛ مقدار قطعی از لیستوفر مهندس محاسب."),
    EstItem("form","قالب‌بندی","مترمربع",3.2,"سطح تقریبی قالب‌بندی."),
    EstItem("cement","سیمان","کیسه ۵۰ کیلویی",7.0,"مصرف تقریبی ملات؛ بتن آماده را دوباره‌شماری نکن."),
    EstItem("sand","ماسه","مترمکعب",0.42,"برای ملات و زیرسازی."),
    EstItem("brick","آجر یا بلوک","عدد",55.0,"باید با نوع دیوار و سطح واقعی بازشوها اصلاح شود."),
    EstItem("plaster","گچ و خاک و سفیدکاری","مترمربع",2.4,"سطح تقریبی نازک‌کاری دیوار و سقف."),
    EstItem("tile","سرامیک کف","مترمربع",1.05,"ضریب اولیه با پرت؛ از پلان معماری دقیق شود."),
    EstItem("stone","سنگ نما","مترمربع",0.35,"شاخص اولیه؛ نما و ارتفاع تعیین‌کننده‌اند."),
    EstItem("window","پنجره و شیشه","مترمربع",0.12,"از ابعاد بازشوهای نقشه معماری محاسبه شود."),
    EstItem("electric","برق و کابل‌کشی","مترمربع زیربنا",1.0,"شاخص تجمیعی، نیازمند ریزمتره برق."),
    EstItem("mechanic","تأسیسات مکانیکی","مترمربع زیربنا",1.0,"شاخص تجمیعی، نیازمند نقشه مکانیک."),
    EstItem("floor","کف‌سازی و ملات","مترمربع",1.0,"ضخامت و نوع کف‌سازی باید مشخص شود."),
    EstItem("roof","عایق‌کاری بام","مترمربع",0.22,"تقریب مساحت بام؛ جزئیات اجرایی لازم است."),
    EstItem("doors","درب‌ها","عدد",0.12,"تعداد واقعی از پلان معماری استخراج شود.")
)

class BuildingEstimatorActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MaterialTheme{BuildingEstimatorScreen()}}}
}

@Composable
private fun BuildingEstimatorScreen(){
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val prefs=remember{ctx.getSharedPreferences("sazehban_data",android.content.Context.MODE_PRIVATE)}
    var project by remember{mutableStateOf(prefs.getString("est_project","")?:"")}
    var selectedCity by remember{mutableStateOf(prefs.getString("est_city","شیراز")?:"شیراز")}
    var cityMenu by remember{mutableStateOf(false)}
    var newCity by remember{mutableStateOf("")}
    var land by remember{mutableStateOf(prefs.getString("est_land","509")?:"509")}
    var occupancy by remember{mutableStateOf(prefs.getString("est_occ","60")?:"60")}
    var floors by remember{mutableStateOf(prefs.getString("est_floors","4")?:"4")}
    var basement by remember{mutableStateOf(prefs.getString("est_basement","0")?:"0")}
    var waste by remember{mutableStateOf(prefs.getString("est_waste","5")?:"5")}
    var height by remember{mutableStateOf(prefs.getString("est_height","3.2")?:"3.2")}
    var structure by remember{mutableStateOf(prefs.getString("est_structure","بتنی")?:"بتنی")}
    var notice by remember{mutableStateOf("")}
    val factors=remember{mutableStateMapOf<String,String>().apply{estItems.forEach{put(it.key,prefs.getString("est_factor_"+it.key,it.factor.toString())?:it.factor.toString())}}}
    val prices=remember(selectedCity){mutableStateMapOf<String,String>().apply{estItems.forEach{put(it.key,prefs.getString("est_price_"+selectedCity+"_"+it.key,"0")?:"0")}}}
    val stages=listOf("مجوز و تجهیز کارگاه","خاکبرداری و فونداسیون","اسکلت و سقف‌ها","دیوارچینی و سفت‌کاری","تأسیسات برق و مکانیک","نما و پنجره","نازک‌کاری و کف","آزمایش و تحویل")
    val weights=listOf(8,12,25,15,15,10,12,3)
    val progress=remember{mutableStateMapOf<String,Float>().apply{stages.forEachIndexed{i,n->put(n,prefs.getFloat("est_progress_"+i,0f))}}}
    fun n(s:String):Double=s.replace(',','.').filter{it.isDigit()||it=='.'}.toDoubleOrNull()?:0.0
    val landN=n(land);val occ=n(occupancy).coerceIn(0.0,100.0);val floorN=n(floors).toInt().coerceAtLeast(0);val basementN=n(basement).toInt().coerceAtLeast(0)
    val footprint=landN*occ/100.0;val above=footprint*floorN;val below=footprint*basementN;val total=above+below;val wasteN=n(waste).coerceIn(0.0,50.0)/100.0
    val lines=estItems.map{item->val base=if(item.key=="roof")footprint else total;val qty=ceil(base*n(factors[item.key]?:item.factor.toString())*(1+wasteN)*100)/100;val price=n(prices[item.key]?:"0");Triple(item,qty,price)}
    val sum=lines.sumOf{(_,q,p)->(q*p).toLong()}
    val overall=stages.mapIndexed{i,s->(progress[s]?:0f)*weights[i]}.sum()/100f
    fun save(){
        val e=prefs.edit().putString("est_project",project).putString("est_city",selectedCity).putString("est_land",land).putString("est_occ",occupancy).putString("est_floors",floors).putString("est_basement",basement).putString("est_waste",waste).putString("est_height",height).putString("est_structure",structure)
        factors.forEach{(k,v)->e.putString("est_factor_"+k,v)};prices.forEach{(k,v)->e.putString("est_price_"+selectedCity+"_"+k,v)}
        stages.forEachIndexed{i,s->e.putFloat("est_progress_"+i,progress[s]?:0f)}
        e.apply()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
        Text("متره، برآورد مصالح و پیشرفت پروژه",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
        Text("برآورد مقدماتی است؛ مقدار قطعی سازه باید از نقشه اجرایی و تأیید مهندس محاسب به دست آید.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(project,{project=it},label={Text("نام پروژه")},modifier=Modifier.fillMaxWidth())
        Text("شهر محل اجرای پروژه",fontWeight=FontWeight.Bold)
        Box {
            OutlinedButton(onClick={cityMenu=true},modifier=Modifier.fillMaxWidth()) { Text("شهر مبنای قیمت: "+selectedCity) }
            DropdownMenu(expanded=cityMenu,onDismissRequest={cityMenu=false}) {
                estimateCities.forEach { city -> DropdownMenuItem(text={Text(city)},onClick={save();selectedCity=city;cityMenu=false}) }
            }
        }
        OutlinedTextField(newCity,{newCity=it},label={Text("افزودن شهر دیگر")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedButton(onClick={if(newCity.trim().isNotEmpty()){save();selectedCity=newCity.trim();newCity="";cityMenu=false}},modifier=Modifier.fillMaxWidth()) { Text("استفاده از شهر جدید") }
        Text("قیمت‌ها و دستمزدهای واردشده برای هر شهر جداگانه ذخیره می‌شوند.",style=MaterialTheme.typography.bodySmall)
        Text("مشخصات زمین و ساختمان",fontWeight=FontWeight.Bold)
        OutlinedTextField(land,{land=it},label={Text("مساحت زمین (مترمربع)")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(occupancy,{occupancy=it},label={Text("درصد سطح اشغال")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(floors,{floors=it},label={Text("تعداد طبقات روی زمین")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(basement,{basement=it},label={Text("تعداد زیرزمین")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(height,{height=it},label={Text("ارتفاع متوسط هر طبقه (متر)")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(waste,{waste=it},label={Text("درصد پرت مصالح")},modifier=Modifier.fillMaxWidth())
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("بتنی","فلزی").forEach{FilterChip(selected=structure==it,onClick={structure=it},label={Text(it)})}}
        Card{Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text("نتیجه زیربنا",fontWeight=FontWeight.Bold)
            Text("سطح اشغال: "+String.format(Locale.US,"%.2f",footprint)+" مترمربع")
            Text("زیربنای روی زمین: "+String.format(Locale.US,"%.2f",above)+" مترمربع")
            Text("زیربنای زیرزمین: "+String.format(Locale.US,"%.2f",below)+" مترمربع")
            Text("مجموع زیربنا: "+String.format(Locale.US,"%.2f",total)+" مترمربع",fontWeight=FontWeight.Bold)
            Text("ارتفاع تقریبی روی زمین: "+String.format(Locale.US,"%.2f",n(height)*floorN)+" متر")
        }}
        Button(onClick={save();notice="مشخصات پروژه ذخیره شد."},modifier=Modifier.fillMaxWidth()){Text("ذخیره مشخصات")}
        Divider()
        Text("متره مصالح و قیمت",fontWeight=FontWeight.Bold)
        Text("قیمت واحد را به تومان وارد کن. ضرایب قابل ویرایش و صرفاً نقطه شروع هستند. قیمت بازار هنوز خودکار و زنده دریافت نمی‌شود؛ برای هر شهر باید قیمت معتبر و تاریخ آن ثبت شود.",style=MaterialTheme.typography.bodySmall)
        lines.forEach{(item,qty,price)->Card{Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(item.title,fontWeight=FontWeight.Bold);Text(item.note,style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(factors[item.key]?:item.factor.toString(),{factors[item.key]=it},label={Text("ضریب مصرف به ازای هر مترمربع")},modifier=Modifier.fillMaxWidth(),singleLine=true)
            OutlinedTextField(prices[item.key]?:"0",{prices[item.key]=it},label={Text("قیمت واحد ("+item.unit+") به تومان")},modifier=Modifier.fillMaxWidth(),singleLine=true)
            Text("مقدار برآوردی: "+String.format(Locale.US,"%.2f",qty)+" "+item.unit)
            Text("هزینه: "+String.format(Locale.US,"%,d",(qty*price).toLong())+" تومان",fontWeight=FontWeight.SemiBold)
        }}}
        Card{Column(Modifier.padding(12.dp)){Text("جمع اقلام قیمت‌گذاری‌شده",fontWeight=FontWeight.Bold);Text(String.format(Locale.US,"%,d",sum)+" تومان",style=MaterialTheme.typography.headlineSmall,color=MaterialTheme.colorScheme.primary);Text("اقلام با قیمت صفر در جمع وارد نمی‌شوند.",style=MaterialTheme.typography.bodySmall)}}
        Button(onClick={save();notice="ضرایب و قیمت‌های واردشده ذخیره شد."},modifier=Modifier.fillMaxWidth()){Text("ذخیره ضرایب و قیمت‌ها")}
        Divider()
        Text("گزارش پیشرفت فیزیکی",fontWeight=FontWeight.Bold)
        Text("درصد هر مرحله را مطابق کار واقعی کارگاه تعیین کن؛ وزن مراحل مجموعاً ۱۰۰ درصد است.",style=MaterialTheme.typography.bodySmall)
        stages.forEachIndexed{i,s->Column{
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(s,fontWeight=FontWeight.Medium);Text((progress[s]?:0f).toInt().toString()+"٪")}
            Slider(value=progress[s]?:0f,onValueChange={progress[s]=it},valueRange=0f..100f)
            Text("وزن در پیشرفت کل: "+weights[i]+"٪",style=MaterialTheme.typography.labelSmall)
        }}
        Card{Column(Modifier.padding(12.dp)){Text("پیشرفت کل پروژه",fontWeight=FontWeight.Bold);Text(String.format(Locale.US,"%.1f",overall)+"٪",style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary);LinearProgressIndicator(progress=(overall.coerceIn(0f,100f)/100f),modifier=Modifier.fillMaxWidth())}}
        Button(onClick={save();notice="گزارش پیشرفت ذخیره شد."},modifier=Modifier.fillMaxWidth()){Text("ذخیره گزارش پیشرفت")}
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold)
        Text("این نسخه هنوز متره دقیق تیرچه و فوم، لیستوفر میلگرد، آجر بر اساس سطح واقعی دیوار، سنگ نما و پنجره بر اساس ابعاد نقشه، و ریزمتره برق و مکانیک را انجام نمی‌دهد. برای آن‌ها نقشه معماری، سازه و تأسیسات لازم است. قیمت زنده نیز به شهر و منبع معتبر قیمت نیاز دارد.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
    }
}
