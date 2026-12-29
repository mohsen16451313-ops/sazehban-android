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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.util.Locale
import java.math.BigDecimal
import java.math.RoundingMode
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

private const val MAX_PRICE_FEED_BYTES = 1_048_576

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
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val language=SazehbanLanguage.load(this)
        val selectedProject=intent.getStringExtra("project_name")?.takeIf{it.isNotBlank()}
            ?:getSharedPreferences("sazehban_data",android.content.Context.MODE_PRIVATE).getString("project_name","پروژه نمونه")
            ?: "پروژه نمونه"
        setContent { SazehbanTheme {CompositionLocalProvider(LocalSazehbanLanguage provides language,LocalLayoutDirection provides if(language.isRtl)LayoutDirection.Rtl else LayoutDirection.Ltr){BuildingEstimatorScreen(selectedProject)}}}
    }
}

@Composable
private fun BuildingEstimatorScreen(projectName:String){
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val prefs=remember{ctx.getSharedPreferences("sazehban_data",android.content.Context.MODE_PRIVATE)}
    val projectToken=remember(projectName){android.util.Base64.encodeToString(projectName.trim().toByteArray(Charsets.UTF_8),android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)}
    val scopedKey:(String)->String={raw->"estimator_"+projectToken+"_"+raw.removePrefix("est_")}
    // Import the old global estimator data only once, into the project active during migration.
    val legacyOwnerKey="estimator_legacy_owner_project_v1"
    if(!prefs.contains(legacyOwnerKey)){
        prefs.edit().putString(legacyOwnerKey,projectName).apply()
    }
    if(prefs.getString(legacyOwnerKey,null)==projectName && !prefs.getBoolean(scopedKey("est_migrated_v1"),false)){
        val edit=prefs.edit()
        prefs.all.forEach{(key,value)->
            if(key.startsWith("est_") && key!="estimator_legacy_owner_project_v1"){
                val destination=scopedKey(key)
                if(!prefs.contains(destination)){
                    when(value){
                        is String->edit.putString(destination,value)
                        is Boolean->edit.putBoolean(destination,value)
                        is Int->edit.putInt(destination,value)
                        is Long->edit.putLong(destination,value)
                        is Float->edit.putFloat(destination,value)
                        is Set<*>->edit.putStringSet(destination,value.filterIsInstance<String>().toSet())
                    }
                }
            }
        }
        edit.putBoolean(scopedKey("est_migrated_v1"),true).apply()
    }
    // One-time migration: historical estimator unit prices were stored in toman.
    // Convert every saved city/item price to rial before reading it into the UI.
    if (!prefs.getBoolean("estimator_toman_to_rial_v1", false)) {
        val edit = prefs.edit()
        prefs.all.keys.filter { key -> key.startsWith("est_price_") }.forEach { key ->
            val isPriceEntry = estItems.any { item -> key.endsWith("_" + item.key) }
            if (isPriceEntry) {
                val oldValue = prefs.getString(key, null)
                if (oldValue != null) {
                    runCatching {
                        BigDecimal(oldValue.trim().replace(",", ""))
                            .multiply(BigDecimal.TEN)
                            .setScale(0, RoundingMode.HALF_UP)
                            .toPlainString()
                    }.onSuccess { edit.putString(key, it) }
                }
            }
        }
        edit.putBoolean("estimator_toman_to_rial_v1", true).apply()
    }
    var project by remember(projectName){mutableStateOf(prefs.getString(scopedKey("est_project"),projectName)?:projectName)}
    var selectedCity by remember{mutableStateOf(prefs.getString(scopedKey("est_city"),"شیراز")?:"شیراز")}
    var cityMenu by remember{mutableStateOf(false)}
    var newCity by remember{mutableStateOf("")}
    var land by remember{mutableStateOf(prefs.getString(scopedKey("est_land"),"509")?:"509")}
    var occupancy by remember{mutableStateOf(prefs.getString(scopedKey("est_occ"),"60")?:"60")}
    var floors by remember{mutableStateOf(prefs.getString(scopedKey("est_floors"),"4")?:"4")}
    var basement by remember{mutableStateOf(prefs.getString(scopedKey("est_basement"),"0")?:"0")}
    var waste by remember{mutableStateOf(prefs.getString(scopedKey("est_waste"),"5")?:"5")}
    var height by remember{mutableStateOf(prefs.getString(scopedKey("est_height"),"3.2")?:"3.2")}
    var structure by remember{mutableStateOf(prefs.getString(scopedKey("est_structure"),"بتنی")?:"بتنی")}
    var notice by remember{mutableStateOf("")}
    var estimateSearch by remember{mutableStateOf("")}
    var appliedEstimateSearch by remember{mutableStateOf("")}
    var priceFeedUrl by remember{mutableStateOf(prefs.getString(scopedKey("est_price_feed_url"), "") ?: "")}
    var priceUpdatedAt by remember{mutableStateOf(prefs.getString(scopedKey("est_price_updated_at"), "") ?: "")}
    var priceSource by remember{mutableStateOf(prefs.getString(scopedKey("est_price_source"), "ورود دستی") ?: "ورود دستی")}
    val scope = rememberCoroutineScope()
    val manualOverrides = remember{mutableStateMapOf<String,Boolean>().apply{estItems.forEach{put(it.key,prefs.getBoolean(scopedKey("est_manual_"+it.key),false))}}}
    val factors=remember{mutableStateMapOf<String,String>().apply{estItems.forEach{put(it.key,prefs.getString(scopedKey("est_factor_"+it.key),it.factor.toString())?:it.factor.toString())}}}
    val prices=remember(selectedCity){mutableStateMapOf<String,String>().apply{estItems.forEach{put(it.key,prefs.getString(scopedKey("est_price_"+selectedCity+"_"+it.key),"0")?:"0")}}}
    val stages=listOf("مجوز و تجهیز کارگاه","خاکبرداری و فونداسیون","اسکلت و سقف‌ها","دیوارچینی و سفت‌کاری","تأسیسات برق و مکانیک","نما و پنجره","نازک‌کاری و کف","آزمایش و تحویل")
    val weights=listOf(8,12,25,15,15,10,12,3)
    val progress=remember{mutableStateMapOf<String,Float>().apply{stages.forEachIndexed{i,n->put(n,prefs.getFloat(scopedKey("est_progress_"+i),0f))}}}
    fun n(s:String):Double = SazehbanFormat.parseDecimal(s, 6)?.toDouble()
        ?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val landN=n(land).coerceAtMost(1_000_000_000.0)
    val occ=n(occupancy).coerceIn(0.0,100.0)
    val floorN=(SazehbanFormat.parseRial(floors) ?: 0L).coerceIn(0L,200L).toInt()
    val basementN=(SazehbanFormat.parseRial(basement) ?: 0L).coerceIn(0L,50L).toInt()
    val footprint=landN*occ/100.0;val above=footprint*floorN;val below=footprint*basementN;val total=above+below;val wasteN=n(waste).coerceIn(0.0,50.0)/100.0
    val lines=estItems.map{item->
        val base=if(item.key=="roof")footprint else total
        val factor=n(factors[item.key]?:item.factor.toString()).coerceAtMost(1_000_000.0)
        val qty=ceil(base*factor*(1+wasteN)*100)/100
        val price=SazehbanFormat.parseRial(prices[item.key]?:"0") ?: 0L
        Triple(item,qty,price)
    }
    // Keep aggregate money in arbitrary-precision decimal; never saturate to Long.MAX_VALUE.
    val sum=lines.fold(BigDecimal.ZERO){acc,(_,q,p)->
        acc.add(BigDecimal.valueOf(q).multiply(BigDecimal.valueOf(p)).setScale(0,RoundingMode.HALF_UP))
    }
    val overall=stages.mapIndexed{i,s->(progress[s]?:0f)*weights[i]}.sum()/100f
    fun save():Boolean {
        val landValue=SazehbanFormat.parseDecimal(land,6)?.toDouble()
        val occupancyValue=SazehbanFormat.parseDecimal(occupancy,6)?.toDouble()
        val floorValue=SazehbanFormat.parseRial(floors)
        val basementValue=SazehbanFormat.parseRial(basement)
        val heightValue=SazehbanFormat.parseDecimal(height,6)?.toDouble()
        val wasteValue=SazehbanFormat.parseDecimal(waste,6)?.toDouble()
        val factorsValid=factors.values.all{raw->SazehbanFormat.parseDecimal(raw,6)?.toDouble()?.let{it.isFinite()&&it>=0.0&&it<=1_000_000.0}==true}
        val pricesValid=prices.values.all{raw->SazehbanFormat.parseRial(raw)?.let{it>=0L}==true}
        val valid=project.isNotBlank()&&landValue!=null&&landValue.isFinite()&&landValue>0.0&&landValue<=1_000_000_000.0&&
            occupancyValue!=null&&occupancyValue.isFinite()&&occupancyValue in 0.0..100.0&&
            floorValue!=null&&floorValue in 1L..200L&&basementValue!=null&&basementValue in 0L..50L&&
            heightValue!=null&&heightValue.isFinite()&&heightValue>0.0&&heightValue<=100.0&&
            wasteValue!=null&&wasteValue.isFinite()&&wasteValue in 0.0..50.0&&factorsValid&&pricesValid
        if(!valid){notice="ذخیره انجام نشد: مساحت، درصدها، تعداد طبقات، ارتفاع، ضرایب و قیمت‌ها باید عدد معتبر و در محدوده مجاز باشند. ورودی نامعتبر به صفر تبدیل نمی‌شود.";return false}
        val e=prefs.edit().putString(scopedKey("est_project"),project).putString(scopedKey("est_city"),selectedCity).putString(scopedKey("est_land"),land).putString(scopedKey("est_occ"),occupancy).putString(scopedKey("est_floors"),floors).putString(scopedKey("est_basement"),basement).putString(scopedKey("est_waste"),waste).putString(scopedKey("est_height"),height).putString(scopedKey("est_structure"),structure)
        factors.forEach{(k,v)->e.putString(scopedKey("est_factor_"+k),v)};prices.forEach{(k,v)->e.putString(scopedKey("est_price_"+selectedCity+"_"+k),v)}
        manualOverrides.forEach{(k,v)->e.putBoolean(scopedKey("est_manual_"+k),v)}
        e.putString(scopedKey("est_price_feed_url"),priceFeedUrl).putString(scopedKey("est_price_updated_at"),priceUpdatedAt).putString(scopedKey("est_price_source"),priceSource)
        stages.forEachIndexed{i,s->e.putFloat(scopedKey("est_progress_"+i),progress[s]?:0f)}
        val committed=e.commit()
        if(!committed)notice="ذخیره مشخصات پروژه در حافظه دستگاه ناموفق بود."
        return committed
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
        Text(tr("متره، برآورد مصالح و پیشرفت پروژه"),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
        Text(tr("برآورد مقدماتی است؛ مقدار قطعی سازه باید از نقشه اجرایی و تأیید مهندس محاسب به دست آید."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(project,{project=it},label={Text(tr("نام پروژه"))},modifier=Modifier.fillMaxWidth())
        Text(tr("شهر محل اجرای پروژه"),fontWeight=FontWeight.Bold)
        Box {
            OutlinedButton(onClick={cityMenu=true},modifier=Modifier.fillMaxWidth()) { Text(tr("شهر مبنای قیمت: ")+selectedCity) }
            DropdownMenu(expanded=cityMenu,onDismissRequest={cityMenu=false}) {
                estimateCities.forEach { city -> DropdownMenuItem(text={Text(tr(city))},onClick={if(save()){selectedCity=city;cityMenu=false}}) }
            }
        }
        OutlinedTextField(newCity,{newCity=it},label={Text(tr("افزودن شهر دیگر"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedButton(onClick={if(newCity.trim().isNotEmpty()&&save()){selectedCity=newCity.trim();newCity="";cityMenu=false}},modifier=Modifier.fillMaxWidth()) { Text(tr("استفاده از شهر جدید")) }
        Text(tr("قیمت‌ها و دستمزدهای واردشده برای هر شهر جداگانه ذخیره می‌شوند."),style=MaterialTheme.typography.bodySmall)
        Text(tr("مشخصات زمین و ساختمان"),fontWeight=FontWeight.Bold)
        OutlinedTextField(land,{land=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("مساحت زمین (مترمربع)"))},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(occupancy,{occupancy=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("درصد سطح اشغال"))},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(floors,{floors=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("تعداد طبقات روی زمین"))},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(basement,{basement=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("تعداد زیرزمین"))},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(height,{height=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("ارتفاع متوسط هر طبقه (متر)"))},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(waste,{waste=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("درصد پرت مصالح"))},modifier=Modifier.fillMaxWidth())
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("بتنی","فلزی").forEach{FilterChip(selected=structure==it,onClick={structure=it},label={Text(tr(it))})}}
        Card{Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(tr("نتیجه زیربنا"),fontWeight=FontWeight.Bold)
            Text(tr("سطح اشغال: ")+String.format(Locale.US,"%.2f",footprint)+" مترمربع")
            Text(tr("زیربنای روی زمین: ")+String.format(Locale.US,"%.2f",above)+" مترمربع")
            Text(tr("زیربنای زیرزمین: ")+String.format(Locale.US,"%.2f",below)+" مترمربع")
            Text(tr("مجموع زیربنا: ")+String.format(Locale.US,"%.2f",total)+" مترمربع",fontWeight=FontWeight.Bold)
            Text(tr("ارتفاع تقریبی روی زمین: ")+String.format(Locale.US,"%.2f",n(height)*floorN)+" متر")
        }}
        Button(onClick={if(save())notice="مشخصات پروژه «$project» ذخیره شد."},modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره مشخصات"))}
        HorizontalDivider()
        Text(tr("متره مصالح و قیمت"),fontWeight=FontWeight.Bold)
        OutlinedTextField(estimateSearch,{estimateSearch=it},label={Text(tr("جست‌وجوی مصالح، واحد، شرح یا کد قلم"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.fillMaxWidth()){
            Button(onClick={appliedEstimateSearch=estimateSearch.trim()},modifier=Modifier.weight(1f)){Text(tr("تأیید و اجرای جست‌وجو"))}
            OutlinedButton(onClick={estimateSearch="";appliedEstimateSearch=""}){Text(tr("پاک‌کردن"))}
        }
        Text(tr("تمام مبالغ به ریال هستند. قیمت خودکار از نشانی منبع JSON دریافت می‌شود؛ قیمت دستی هر قلم اولویت دارد و با به‌روزرسانی خودکار بازنویسی نمی‌شود."),style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(priceFeedUrl,{priceFeedUrl=it},label={Text(tr("نشانی منبع قیمت JSON"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
        Text(tr("قالب منبع: {\"city\":\"شیراز\",\"currency\":\"IRR\",\"updatedAt\":\"2026-12-21T10:00:00Z\",\"prices\":{\"concrete\":45000000,\"rebar\":420000}}"),style=MaterialTheme.typography.bodySmall)
        Text(tr("آخرین به‌روزرسانی: ")+(priceUpdatedAt.ifBlank{"هنوز دریافت نشده"})+" | منبع: "+priceSource,style=MaterialTheme.typography.bodySmall)
        Button(onClick={
            if(!save()) { /* save() reports the validation or persistence error. */ }
            else if(priceFeedUrl.isBlank()){notice="ابتدا نشانی منبع قیمت معتبر را وارد کن."} else scope.launch {
                notice="در حال دریافت قیمت‌های روز..."
                try {
                    val payload=withContext(Dispatchers.IO){
                        if(!priceFeedUrl.startsWith("https://", ignoreCase=true)) throw IllegalStateException("برای امنیت، نشانی منبع باید با HTTPS شروع شود.")
                        val url = URL(priceFeedUrl)
                        if (!url.protocol.equals("https", ignoreCase = true) || url.userInfo != null) {
                            throw IllegalStateException("نشانی منبع باید HTTPS و بدون اطلاعات ورود در URL باشد.")
                        }
                        val connection=(url.openConnection() as HttpURLConnection).apply {
                            requestMethod="GET"; connectTimeout=12000; readTimeout=12000
                            instanceFollowRedirects=false; useCaches=false
                            setRequestProperty("Accept","application/json")
                        }
                        try {
                            if(connection.responseCode !in 200..299) throw IllegalStateException("خطای سرور یا تغییرمسیر غیرمجاز: ${connection.responseCode}")
                            val contentType=connection.contentType.orEmpty().substringBefore(';').trim()
                            if(contentType.isNotBlank() && contentType !in setOf("application/json","application/ld+json")) {
                                throw IllegalStateException("نوع پاسخ منبع JSON نیست.")
                            }
                            if(connection.contentLengthLong > MAX_PRICE_FEED_BYTES) throw IllegalStateException("حجم پاسخ منبع از یک مگابایت بیشتر است.")
                            connection.inputStream.use { input ->
                                val output=ByteArrayOutputStream()
                                val buffer=ByteArray(8192)
                                var total=0
                                while(true) {
                                    val count=input.read(buffer)
                                    if(count<0) break
                                    total+=count
                                    if(total>MAX_PRICE_FEED_BYTES) throw IllegalStateException("حجم پاسخ منبع از یک مگابایت بیشتر است.")
                                    output.write(buffer,0,count)
                                }
                                output.toString("UTF-8")
                            }
                        } finally { connection.disconnect() }
                    }
                    val root=JSONObject(payload)
                    val currency=root.optString("currency","").uppercase(Locale.ROOT)
                    if(currency!="IRR") throw IllegalStateException("واحد منبع قیمت باید IRR (ریال) باشد.")
                    val feedCity=root.optString("city","").trim()
                    if(feedCity.isBlank()) throw IllegalStateException("منبع قیمت باید شهر قیمت‌گذاری را صریحاً اعلام کند.")
                    if(feedCity!=selectedCity) throw IllegalStateException("قیمت‌های دریافتی مربوط به شهر $feedCity است، نه $selectedCity.")
                    val data=root.optJSONObject("prices") ?: throw IllegalStateException("ساختار منبع فاقد بخش prices است.")
                    val stagedPrices=linkedMapOf<String,String>()
                    estItems.forEach { item ->
                        if(data.has(item.key) && manualOverrides[item.key] != true) {
                            val raw=data.get(item.key)
                            val amount=runCatching { BigDecimal(raw.toString()).setScale(0,RoundingMode.HALF_UP) }
                                .getOrElse { throw IllegalStateException("قیمت قلم ${item.title} عدد معتبر نیست.") }
                            if(amount.signum()<=0) throw IllegalStateException("قیمت قلم ${item.title} باید بزرگ‌تر از صفر باشد.")
                            val rial=runCatching { amount.longValueExact() }
                                .getOrElse { throw IllegalStateException("قیمت قلم ${item.title} از محدوده عددی ریال خارج است.") }
                            stagedPrices[item.key]=rial.toString()
                        }
                    }
                    if(stagedPrices.isEmpty()) throw IllegalStateException("قیمت تازه‌ای برای اقلام قابل به‌روزرسانی پیدا نشد.")
                    val previousPrices=stagedPrices.keys.associateWith { prices[it] }
                    val previousUpdatedAt=priceUpdatedAt
                    val previousSource=priceSource
                    stagedPrices.forEach { (key,value) -> prices[key]=value }
                    val newUpdatedAt=root.optString("updatedAt",java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).format(java.util.Date())).take(64)
                    val newSource=root.optString("source","منبع JSON متصل").take(128)
                    priceUpdatedAt=newUpdatedAt
                    priceSource=newSource
                    if(!save()) {
                        previousPrices.forEach { (key,value) -> if(value!=null) prices[key]=value }
                        priceUpdatedAt=previousUpdatedAt
                        priceSource=previousSource
                        throw IllegalStateException("ذخیره اتمی قیمت‌های جدید ناموفق بود؛ مقادیر قبلی حفظ شدند.")
                    }
                    notice="${stagedPrices.size} قلم قیمت با موفقیت به‌روزرسانی شد. قیمت‌های دستی بدون تغییر ماندند."
                } catch(e:Exception){notice="به‌روزرسانی انجام نشد: ${e.message ?: "خطای نامشخص"}"}
            }
        },modifier=Modifier.fillMaxWidth()){Text(tr("به‌روزرسانی خودکار قیمت‌ها")) }
        lines.filter{(item,qty,price)->SazehbanSearch.matchesAny(appliedEstimateSearch,item.title,item.note,item.unit,item.key,qty.toString(),price.toString())}.forEach{(item,qty,price)->Card{Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(tr(item.title),fontWeight=FontWeight.Bold);Text(tr(item.note),style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(factors[item.key]?:item.factor.toString(),{factors[item.key]=SazehbanFormat.normalizeNumericInput(it)},label={Text(tr("ضریب مصرف به ازای هر مترمربع"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
            OutlinedTextField(prices[item.key]?:"0",{prices[item.key]=SazehbanFormat.normalizeNumericInput(it);manualOverrides[item.key]=true},label={Text(tr("قیمت واحد (")+item.unit+") به ریال")},modifier=Modifier.fillMaxWidth(),singleLine=true)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(tr("قیمت‌گذاری دستی"));Switch(checked=manualOverrides[item.key]?:false,onCheckedChange={manualOverrides[item.key]=it;save()})}
            Text(if(manualOverrides[item.key]==true) tr("مبنای قیمت: دستی؛ به‌روزرسانی خودکار این قلم را تغییر نمی‌دهد.") else tr("مبنای قیمت: منبع خودکار؛ در صورت دریافت قیمت جدید جایگزین می‌شود."),style=MaterialTheme.typography.bodySmall)
            Text(tr("مقدار برآوردی: ")+String.format(Locale.US,"%.2f",qty)+" "+item.unit)
            Text(tr("هزینه: ")+java.text.NumberFormat.getIntegerInstance(Locale.US).format(BigDecimal.valueOf(qty).multiply(BigDecimal.valueOf(price)).setScale(0,RoundingMode.HALF_UP))+" ریال",fontWeight=FontWeight.SemiBold)
        }}}
        Card{Column(Modifier.padding(12.dp)){Text(tr("جمع اقلام قیمت‌گذاری‌شده"),fontWeight=FontWeight.Bold);Text(java.text.NumberFormat.getIntegerInstance(Locale.US).format(sum)+" ریال",style=MaterialTheme.typography.headlineSmall,color=MaterialTheme.colorScheme.primary);Text(tr("اقلام با قیمت صفر در جمع وارد نمی‌شوند."),style=MaterialTheme.typography.bodySmall)}}
        Button(onClick={if(save())notice="ضرایب و قیمت‌های پروژه «$project» ذخیره شد."},modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره ضرایب و قیمت‌ها"))}
        HorizontalDivider()
        Text(tr("گزارش پیشرفت فیزیکی"),fontWeight=FontWeight.Bold)
        Text(tr("درصد هر مرحله را مطابق کار واقعی کارگاه تعیین کن؛ وزن مراحل مجموعاً ۱۰۰ درصد است."),style=MaterialTheme.typography.bodySmall)
        stages.forEachIndexed{i,s->Column{
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(tr(s),fontWeight=FontWeight.Medium);Text((progress[s]?:0f).toInt().toString()+"٪")}
            Slider(value=progress[s]?:0f,onValueChange={progress[s]=it},valueRange=0f..100f)
            Text(tr("وزن در پیشرفت کل: ")+weights[i]+"٪",style=MaterialTheme.typography.labelSmall)
        }}
        Card{Column(Modifier.padding(12.dp)){Text(tr("پیشرفت کل پروژه"),fontWeight=FontWeight.Bold);Text(String.format(Locale.US,"%.1f",overall)+"٪",style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary);LinearProgressIndicator(progress = { overall.coerceIn(0f, 100f) / 100f }, modifier = Modifier.fillMaxWidth())}}
        Button(onClick={if(save())notice="گزارش پیشرفت پروژه «$project» ذخیره شد."},modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره گزارش پیشرفت"))}
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold)
        Text(tr("این نسخه هنوز متره دقیق تیرچه و فوم، لیستوفر میلگرد، آجر بر اساس سطح واقعی دیوار، سنگ نما و پنجره بر اساس ابعاد نقشه، و ریزمتره برق و مکانیک را انجام نمی‌دهد. برای آن‌ها نقشه معماری، سازه و تأسیسات لازم است. قیمت زنده نیز به شهر و منبع معتبر قیمت نیاز دارد."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
    }
}
