package ir.sazehban.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import ir.sazehban.app.data.AccountingCurrency
import ir.sazehban.app.data.AccountingNumber
import ir.sazehban.app.data.FinanceContractorEntity
import ir.sazehban.app.data.FinanceContractorBankAccountEntity
import ir.sazehban.app.data.FinanceContractorReceiptEntity
import ir.sazehban.app.data.FinanceContractEntity
import ir.sazehban.app.data.FinanceContractDocumentEntity
import ir.sazehban.app.data.FinancePaymentEntity
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.launch
import androidx.room.withTransaction
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class DirectoryContractor(
    val id:String,val name:String,val trade:String,val phone:String,
    val ibanHash:String,val cardHash:String,val accountHash:String,
    val ibanLast4:String,val cardLast4:String,val accountLast4:String,val createdAt:Long,
    val personnelType:String="CRAFTSMAN"
)
private data class ContractorReceipt(
    val id:String,val contractorId:String,val category:String,val amountRial:Long,
    val date:String,val note:String,val filePath:String,val fileName:String,val createdAt:Long,
    val contractId:String?=null,val paymentId:String?=null,val projectName:String=""
)
private fun directoryDigits(value:String)=value.map{c->when(c){
    in '۰'..'۹'->('0'.code+c.code-'۰'.code).toChar()
    in '٠'..'٩'->('0'.code+c.code-'٠'.code).toChar()
    else->c
}}.filter{it.isLetterOrDigit()}.joinToString("").uppercase(Locale.ROOT)
private fun directorySearchText(value:String):String =
    java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace('ي','ی').replace('ى','ی').replace('ك','ک')
        .replace('ۀ','ه').replace('ة','ه')
        .lowercase(Locale.ROOT).replace(Regex("[\\s\\u200c]+"), " ").trim()
private fun directoryHash(context:Context,value:String):String {
    val normalized=directoryDigits(value)
    if(normalized.isBlank()) return ""
    val alias="sazehban_contractor_bank_hmac_v1"
    val keyStore=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    val key=(keyStore.getKey(alias,null) as? SecretKey) ?: run {
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).setDigests(KeyProperties.DIGEST_SHA256).build())
        generator.generateKey()
    }
    return Mac.getInstance("HmacSHA256").run{
        init(key)
        doFinal(normalized.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
    }
}
private fun directoryFinanceKey(base:String,project:String):String{
    val encoded=android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "${base}_project_${encoded}"
}
private fun directoryProjectKey(project:String)=MessageDigest.getInstance("SHA-256")
    .digest(project.trim().lowercase(Locale.ROOT).toByteArray()).take(16).joinToString(""){"%02x".format(it)}
private fun directoryLegacyProjectKey(project:String)=MessageDigest.getInstance("SHA-256")
    .digest(project.trim().lowercase(Locale.ROOT).toByteArray()).take(12).joinToString(""){"%02x".format(it)}
private fun validIranianIban(value:String):Boolean{
    val iban=directoryDigits(value)
    if(iban.isBlank()) return true
    if(!iban.startsWith("IR")||iban.length!=26||!iban.all{it in '0'..'9'||it in 'A'..'Z'}) return false
    val rearranged=iban.drop(4)+iban.take(4)
    var remainder=0
    for(ch in rearranged){
        val expanded=if(ch.isDigit()) ch.toString() else (ch.code-'A'.code+10).toString()
        for(digit in expanded) remainder=(remainder*10+digit.digitToInt())%97
    }
    return remainder==1
}
private fun validCardNumber(value:String):Boolean{
    val digits=directoryDigits(value)
    if(digits.isBlank()) return true
    if(digits.length!=16||!digits.all(Char::isDigit)) return false
    var sum=0
    digits.reversed().forEachIndexed{index,ch->
        var n=ch.digitToInt()
        if(index%2==1){n*=2;if(n>9)n-=9}
        sum+=n
    }
    return sum%10==0
}
private fun directoryMoney(value:String):Long? =
    AccountingNumber.parseMoneyMinor(value.replace("ریال", "").replace("RIAL", "", ignoreCase = true), AccountingCurrency.IRR)
        ?.takeIf { it > 0L }
private fun directoryDateMillis(value:String):Long? =
    SazehbanFormat.parseDateInputToEpochMillis(value)
private fun directoryMoneyText(value:Long)=String.format(Locale.US,"%,d ریال",value)

/** Convert stored timestamps to the Jalali calendar for user-facing financial reports. */
private fun directoryJalaliDateTime(timestamp:Long, includeTime:Boolean=true):String {
    val calendar=java.util.Calendar.getInstance(Locale.US).apply{timeInMillis=timestamp}
    var gy=calendar.get(java.util.Calendar.YEAR)
    val gm=calendar.get(java.util.Calendar.MONTH)+1
    val gd=calendar.get(java.util.Calendar.DAY_OF_MONTH)
    val gdm=intArrayOf(0,31,59,90,120,151,181,212,243,273,304,334)
    var jy=if(gy>1600) 979 else 0
    if(gy>1600) gy-=1600 else gy-=621
    val gy2=if(gm>2) gy+1 else gy
    var days=365*gy+(gy2+3)/4-(gy2+99)/100+(gy2+399)/400-80+gd+gdm[gm-1]
    jy+=33*(days/12053).toInt()
    days%=12053
    jy+=4*(days/1461).toInt()
    days%=1461
    if(days>365){jy+=((days-1)/365).toInt();days=(days-1)%365}
    val jm=if(days<186) 1+(days/31).toInt() else 7+((days-186)/30).toInt()
    val jd=if(days<186) 1+(days%31).toInt() else 1+((days-186)%30).toInt()
    val date=String.format(Locale.US,"%04d/%02d/%02d",jy,jm,jd)
    return if(includeTime) date+" "+String.format(Locale.US,"%02d:%02d",
        calendar.get(java.util.Calendar.HOUR_OF_DAY),calendar.get(java.util.Calendar.MINUTE)) else date
}

private fun htmlEscape(value:String):String = value.replace("&","&amp;").replace("<","&lt;")
    .replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;")

private fun printContractorFinancialReport(
    context:Context,
    project:String,
    contractor:FinanceContractorEntity,
    contracts:List<FinanceContractEntity>,
    payments:List<FinancePaymentEntity>,
    receipts:List<FinanceContractorReceiptEntity>
) {
    val html=buildString {
        append("<html><head><meta charset='utf-8'><style>")
        append("body{font-family:sans-serif;direction:rtl;padding:24px;color:#222}h1,h2{margin:8px 0}table{width:100%;border-collapse:collapse;margin:12px 0}th,td{border:1px solid #bbb;padding:7px;text-align:right;font-size:12px}th{background:#eee}.muted{color:#555;font-size:11px}")
        append("</style></head><body>")
        append("<h1>گزارش مالی استادکار / همکار</h1>")
        append("<p>پروژه: ${htmlEscape(project)} | نام: ${htmlEscape(contractor.name)} | تخصص: ${htmlEscape(contractor.trade)}</p>")
        val totalContracts = contracts.filter { it.currency == "IRR" }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.totalAmount) }
        val confirmedPayments = payments.filter { it.currency == "IRR" && it.approvalState in setOf("APPROVED", "PAID") }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.amount) }
        val legacyUnverified = payments.filter { it.currency == "IRR" && it.approvalState == "LEGACY_LOCAL_UNVERIFIED" }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.amount) }
        val draftReceiptTotal = receipts.filter { it.reviewState == "DRAFT_REVIEW" }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.amountRial) }
        val remaining = totalContracts - confirmedPayments
        append("<h2>خلاصه گردش حساب (ریال)</h2><table><tr><th>مجموع قراردادها</th><th>پرداخت تأییدشده</th><th>مانده بر اساس پرداخت تأییدشده</th><th>پرداخت قدیمی تأییدنشده</th><th>فیش‌های پیش‌نویس (جدا از پرداخت)</th></tr>")
        append("<tr><td>" + totalContracts + "</td><td>" + confirmedPayments + "</td><td>" + remaining + "</td><td>" + legacyUnverified + "</td><td>" + draftReceiptTotal + "</td></tr></table>")
        append("<p class=muted>فیش‌های پیش‌نویس و سوابق قدیمی تأییدنشده در مانده قطعی کسر نشده‌اند.</p>")
        append("<h2>قراردادها</h2><table><tr><th>عنوان</th><th>مبلغ ریال</th><th>وضعیت</th></tr>")
        contracts.forEach { append("<tr><td>${htmlEscape(it.title)}</td><td>${directoryMoneyText(it.totalAmount)}</td><td>${htmlEscape(it.status)}</td></tr>") }
        append("</table><h2>پرداخت‌ها و درخواست‌ها</h2><table><tr><th>مبلغ</th><th>تاریخ ثبت</th><th>روش</th><th>وضعیت</th><th>جزئیات</th></tr>")
        payments.forEach { p ->
            val method=when(p.paymentMethod){"CASH"->"نقدی";"CARD_TO_CARD"->"کارت‌به‌کارت";"BANK_TRANSFER"->"واریز بانکی";"CHEQUE"->"چک";else->p.paymentMethod}
            val details=listOfNotNull(
                p.bankName,
                p.destinationIdentifierType?.let { "$it •••• ${p.destinationIdentifierLast4.orEmpty()}" },
                p.chequeNumber?.let { "شماره چک: $it" },
                p.chequeIssueDate?.let { "صدور: ${directoryJalaliDateTime(it,false)}" },
                p.chequeDueDate?.let { "سررسید: ${directoryJalaliDateTime(it,false)}" },
                p.referenceNumber?.let { "پیگیری: $it" },
                p.note.takeIf { it.isNotBlank() }
            ).joinToString(" | ")
            append("<tr><td>${directoryMoneyText(p.amount)}</td><td>${directoryJalaliDateTime(p.createdAt)}</td><td>${htmlEscape(method)}</td><td>${htmlEscape(p.approvalState)}</td><td>${htmlEscape(details)}</td></tr>")
        }
        append("</table><h2>فیش‌ها و رسیدها</h2><table><tr><th>تاریخ</th><th>مبلغ</th><th>دسته</th><th>وضعیت</th><th>شرح</th></tr>")
        receipts.forEach { append("<tr><td>${directoryJalaliDateTime(it.receiptDate,false)}</td><td>${directoryMoneyText(it.amountRial)}</td><td>${htmlEscape(it.category)}</td><td>${htmlEscape(it.reviewState)}</td><td>${htmlEscape(it.description)}</td></tr>") }
        append("</table><p class='muted'>این گزارش از سوابق ثبت‌شده در همین دستگاه تهیه شده است. پیش‌نویس یا درخواست پرداخت، به‌تنهایی اثبات انتقال وجه یا تأیید بانکی نیست.</p></body></html>")
    }
    val webView=WebView(context)
    webView.webViewClient=object:WebViewClient(){
        override fun onPageFinished(view:WebView,url:String){
            val manager=context.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val adapter=view.createPrintDocumentAdapter("گزارش مالی ${contractor.name}")
            val attributes=PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(PrintAttributes.Resolution("sazehban","پرینت",300,300))
                .setMinMargins(PrintAttributes.Margins(500,500,500,500))
                .build()
            manager.print("گزارش مالی ${contractor.name}",adapter,attributes)
        }
    }
    webView.loadDataWithBaseURL(null,html,"text/HTML","UTF-8",null)
}

class ContractorDirectoryActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val prefs=getSharedPreferences("sazehban_data",Context.MODE_PRIVATE)
        val project=intent.getStringExtra("project_name")?.takeIf{it.isNotBlank()}
            ?:prefs.getString("project_name","پروژه نمونه")?:"پروژه نمونه"
        setContent { SazehbanTheme {ContractorDirectoryScreen(this,project){finish()}}}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContractorDirectoryScreen(context:Context,project:String,onBack:()->Unit){
    val prefs=remember{context.getSharedPreferences("sazehban_data",Context.MODE_PRIVATE)}
    val database=remember{SazehbanDatabase.get(context)}
    val scope=rememberCoroutineScope()
    val organizationId="local-default-organization"
    val key=remember(project){directoryProjectKey(project)}
    val legacyKey=remember(project){directoryLegacyProjectKey(project)}
    val contractorsKey="contractor_directory_v1_"+key
    val receiptsKey="contractor_receipts_v1_"+key
    val legacyContractorsKey="contractor_directory_v1_"+legacyKey
    val legacyReceiptsKey="contractor_receipts_v1_"+legacyKey
    var contractors by remember{mutableStateOf<List<DirectoryContractor>>(emptyList())}
    var receipts by remember{mutableStateOf<List<ContractorReceipt>>(emptyList())}
    var message by remember{mutableStateOf("")}
    var isLoading by remember{mutableStateOf(true)}
    var linkedContracts by remember{mutableStateOf<List<FinanceContractEntity>>(emptyList())}
    var linkedPayments by remember{mutableStateOf<List<FinancePaymentEntity>>(emptyList())}
    var linkedReceipts by remember{mutableStateOf<List<FinanceContractorReceiptEntity>>(emptyList())}
    var linkedBankAccounts by remember{mutableStateOf<List<FinanceContractorBankAccountEntity>>(emptyList())}
    var linkedContractDocuments by remember{mutableStateOf<Map<String,List<FinanceContractDocumentEntity>>>(emptyMap())}
    var contractTitle by remember{mutableStateOf("")}
    var contractAmount by remember{mutableStateOf("")}
    var contractDescription by remember{mutableStateOf("")}
    var draftEmployer by remember{mutableStateOf("")}
    var draftScope by remember{mutableStateOf("")}
    var draftStartDate by remember{mutableStateOf("")}
    var draftEndDate by remember{mutableStateOf("")}
    var draftPaymentTerms by remember{mutableStateOf("")}
    var draftObligations by remember{mutableStateOf("")}
    var draftWarranty by remember{mutableStateOf("")}
    var draftDelayTerms by remember{mutableStateOf("")}
    var draftDeliveryTerms by remember{mutableStateOf("")}
    var draftDisputeTerms by remember{mutableStateOf("")}
    var contractDocPath by remember{mutableStateOf("")}
    var contractDocName by remember{mutableStateOf("")}
    var paymentAmount by remember{mutableStateOf("")}
    var paymentRecorder by remember{mutableStateOf("")}
    var paymentMethod by remember{mutableStateOf("CASH")}
    var paymentReference by remember{mutableStateOf("")}
    var chequeNumber by remember{mutableStateOf("")}
    var chequeIssueDate by remember{mutableStateOf("")}
    var chequeDueDate by remember{mutableStateOf("")}
    var paymentBankName by remember{mutableStateOf("")}
    var paymentAccountHolder by remember{mutableStateOf("")}
    var paymentIdentifierType by remember{mutableStateOf("CARD")}
    var paymentDestinationIdentifier by remember{mutableStateOf("")}
    var paymentSourceIdentifier by remember{mutableStateOf("")}
    var paymentNote by remember{mutableStateOf("")}
    var paymentContractId by remember{mutableStateOf("")}
    var displayContractors by remember{mutableStateOf<List<DirectoryContractor>>(emptyList())}
    var paymentSearchResults by remember{mutableStateOf<List<Pair<FinancePaymentEntity,String>>>(emptyList())}
    var resultProjectKeys by remember{mutableStateOf<Map<String,String>>(emptyMap())}
    var resultProjectNames by remember{mutableStateOf<Map<String,String>>(emptyMap())}
    var selectedProjectKey by remember{mutableStateOf(key)}
    var searchAllProjects by remember{mutableStateOf(false)}
    var searchExecuted by remember{mutableStateOf(false)}
    // CSV export includes the complete local ledger; bank identifiers remain masked by design.
    var exportContent by remember{mutableStateOf("")}
    var draftExportContent by remember{mutableStateOf("")}
    val draftExportLauncher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->
        if(uri!=null){
            val result=runCatching{context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use{it.write(draftExportContent)} ?: error("امکان ذخیره پیش‌نویس وجود ندارد.")}
            message=if(result.isSuccess) "فایل پیش‌نویس قرارداد برای ویرایش و چاپ ذخیره شد." else "ذخیره فایل قرارداد ناموفق بود: ${result.exceptionOrNull()?.message}"
        }
    }
    val exportLauncher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->
        if(uri!=null){
            val result=runCatching{context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use{it.write("\uFEFF");it.write(exportContent)} ?: error("امکان نوشتن فایل وجود ندارد.")}
            message=if(result.isSuccess) "گزارش مالی استادکار به‌صورت CSV ذخیره شد." else "ساخت خروجی ناموفق بود: ${result.exceptionOrNull()?.message}"
        }
    }
    suspend fun persistContractor(item:DirectoryContractor){
        val dao=database.finance()
        if(dao.contractorById(organizationId,key,item.id)==null){
            dao.insertContractor(FinanceContractorEntity(
                id=item.id,organizationId=organizationId,projectId=key,name=item.name,
                normalizedName=item.name.trim().lowercase(Locale.ROOT),trade=item.trade,phone=item.phone,
                createdAt=item.createdAt,updatedAt=System.currentTimeMillis(),personnelType=item.personnelType
            ))
        }
        val identifiers=listOf(
            Triple("IBAN",item.ibanHash,item.ibanLast4),
            Triple("CARD",item.cardHash,item.cardLast4),
            Triple("ACCOUNT",item.accountHash,item.accountLast4)
        ).filter{it.second.isNotBlank()}
        identifiers.forEach{(type,digest,last4)->
            if(dao.findBankIdentifier(organizationId,key,type,digest).none{it.contractorId==item.id}){
                dao.insertBankAccount(FinanceContractorBankAccountEntity(
                    id=UUID.randomUUID().toString(),organizationId=organizationId,projectId=key,
                    contractorId=item.id,identifierType=type,identifierDigest=digest,last4=last4,
                    bankName=null,accountHolder=null,verifiedByUser=false,createdAt=System.currentTimeMillis()
                ))
            }
        }
    }
    suspend fun refreshLinkedRecords(contractorId:String, projectKey:String=key){
        val dao=database.finance()
        selectedProjectKey=projectKey
        linkedContracts=dao.contractsForContractor(organizationId,projectKey,contractorId)
        linkedPayments=dao.paymentsForContractor(organizationId,projectKey,contractorId)
        linkedReceipts=dao.receiptsForContractor(organizationId,projectKey,contractorId)
        linkedBankAccounts=dao.bankAccountsForContractor(organizationId,projectKey,contractorId)
        linkedContractDocuments=linkedContracts.associate{it.id to dao.contractDocuments(organizationId,projectKey,it.id)}
    }
    fun load(){
        contractors=runCatching{
            val a=JSONArray(prefs.getString(contractorsKey,"[]"))
            (0 until a.length()).map{val o=a.getJSONObject(it);DirectoryContractor(
                o.optString("id"),o.optString("name"),o.optString("trade"),o.optString("phone"),
                o.optString("ibanHash"),o.optString("cardHash"),o.optString("accountHash"),
                o.optString("ibanLast4"),o.optString("cardLast4"),o.optString("accountLast4"),o.optLong("createdAt"),o.optString("personnelType","CRAFTSMAN")
            )}
        }.getOrDefault(emptyList())
        receipts=runCatching{
            val a=JSONArray(prefs.getString(receiptsKey,"[]"))
            (0 until a.length()).map{val o=a.getJSONObject(it);ContractorReceipt(
                o.optString("id"),o.optString("contractorId"),o.optString("category"),o.optLong("amountRial"),
                o.optString("date"),o.optString("note"),o.optString("filePath"),o.optString("fileName"),o.optLong("createdAt"),
                o.optString("contractId").takeIf{it.isNotBlank()},o.optString("paymentId").takeIf{it.isNotBlank()},o.optString("projectName",project)
            )}
        }.getOrDefault(emptyList())
    }
    fun saveContractors(items:List<DirectoryContractor>){
        val a=JSONArray();items.forEach{c->a.put(JSONObject().put("id",c.id).put("name",c.name)
            .put("trade",c.trade).put("phone",c.phone).put("ibanHash",c.ibanHash).put("cardHash",c.cardHash)
            .put("accountHash",c.accountHash).put("ibanLast4",c.ibanLast4).put("cardLast4",c.cardLast4)
            .put("accountLast4",c.accountLast4).put("createdAt",c.createdAt).put("personnelType",c.personnelType))}
        prefs.edit().putString(contractorsKey,a.toString()).apply();contractors=items
        items.forEach{item->scope.launch{runCatching{persistContractor(item)}.onFailure{message="ثبت در پایگاه حسابداری انجام نشد: ${it.message}"}}}
    }
    suspend fun saveReceipts(items:List<ContractorReceipt>){
        val array=JSONArray()
        items.forEach{r->array.put(JSONObject().put("id",r.id).put("contractorId",r.contractorId)
            .put("category",r.category).put("amountRial",r.amountRial).put("date",r.date).put("note",r.note)
            .put("filePath",r.filePath).put("fileName",r.fileName).put("createdAt",r.createdAt)
            .put("contractId",r.contractId).put("paymentId",r.paymentId).put("projectName",r.projectName.ifBlank{project}))}
        val committed=prefs.edit().putString(receiptsKey,array.toString()).commit()
        if(!committed) throw IllegalStateException("ذخیره فهرست فیش‌های پروژه در حافظه دستگاه ناموفق بود.")
        receipts=items
        database.withTransaction {
            val dao=database.finance()
            items.forEach{r->
                if(dao.receiptById(organizationId,key,r.id)==null){
                    val parsedDate=directoryDateMillis(r.date) ?: throw IllegalArgumentException("تاریخ فیش معتبر نیست.")
                    dao.insertReceipt(FinanceContractorReceiptEntity(
                        id=r.id,organizationId=organizationId,projectId=key,contractorId=r.contractorId,
                        contractId=r.contractId,paymentId=r.paymentId,category=r.category,amountRial=r.amountRial,
                        receiptDate=parsedDate,description=r.note,attachmentPath=r.filePath,
                        attachmentName=r.fileName,reviewState="DRAFT_REVIEW",createdAt=r.createdAt
                    ))
                }
            }
        }
        items.lastOrNull()?.let{refreshLinkedRecords(it.contractorId)}
    }
    LaunchedEffect(key){
        // Contractor/receipt records historically used a 12-byte project digest,
        // while the rest of the app now uses the canonical 16-byte digest.
        // Migrate both local JSON indexes and Room rows before loading this screen.
        if(!prefs.contains(contractorsKey) && prefs.contains(legacyContractorsKey)) {
            prefs.edit().putString(contractorsKey,prefs.getString(legacyContractorsKey,"[]") ?: "[]").apply()
        }
        if(!prefs.contains(receiptsKey) && prefs.contains(legacyReceiptsKey)) {
            prefs.edit().putString(receiptsKey,prefs.getString(legacyReceiptsKey,"[]") ?: "[]").apply()
        }
        val legacyTables=listOf("finance_contractors","finance_contractor_bank_accounts",
            "finance_contractor_receipts","finance_contracts","finance_contract_documents",
            "finance_payments","finance_expenses","finance_approvals","audit_log")
        runCatching {
            database.withTransaction {
                val sql=database.openHelper.writableDatabase
                legacyTables.forEach { table ->
                    sql.execSQL("UPDATE $table SET projectId = ? WHERE organizationId = ? AND projectId = ?",
                        arrayOf(key,organizationId,legacyKey))
                }
            }
        }.onFailure { message="انتقال سوابق قدیمی استادکاران به شناسه استاندارد پروژه انجام نشد: ${it.message}" }
        load()
        val dao=database.finance()
        // Import the existing local finance ledger once by stable legacy IDs. This preserves old contracts
        // and payments without counting unverified legacy payments as approved transfers.
        val legacyContracts=runCatching{JSONArray(prefs.getString(directoryFinanceKey("fin_contracts",project),"[]"))}.getOrDefault(JSONArray())
        val contractorIdsByLegacyContract=mutableMapOf<Long,String>()
        for(i in 0 until legacyContracts.length()){
            val item=legacyContracts.optJSONObject(i)?:continue
            val legacyId=item.optLong("id")
            val contractorName=item.optString("name").trim()
            if(legacyId==0L||contractorName.isBlank()) continue
            val normalized=contractorName.lowercase(Locale.ROOT)
            val matches=dao.contractorsByNormalizedName(organizationId,key,normalized)
            val contractor=matches.singleOrNull()?:if(matches.isEmpty()){
                FinanceContractorEntity(
                    id="legacy-contractor-${legacyId}",organizationId=organizationId,projectId=key,
                    name=contractorName,normalizedName=normalized,trade=item.optString("trade"),
                    phone=null,createdAt=legacyId,updatedAt=System.currentTimeMillis()
                ).also{runCatching{dao.insertContractor(it)}}
            }else null
            if(contractor!=null){
                contractorIdsByLegacyContract[legacyId]=contractor.id
                runCatching{dao.insertContractIfAbsent(FinanceContractEntity(
                    id="legacy-contract-${legacyId}",organizationId=organizationId,projectId=key,
                    contractorId=contractor.id,title=item.optString("trade").ifBlank{"قرارداد استادکار"},
                    totalAmount=item.optLong("total").coerceAtLeast(0L),currency="IRR",
                    status="LEGACY_LOCAL",startDate=null,endDate=null,createdAt=legacyId,
                    updatedAt=System.currentTimeMillis()
                ))}
            }
        }
        val legacyPayments=runCatching{JSONArray(prefs.getString(directoryFinanceKey("fin_payments",project),"[]"))}.getOrDefault(JSONArray())
        for(i in 0 until legacyPayments.length()){
            val item=legacyPayments.optJSONObject(i)?:continue
            val legacyPaymentId=item.optLong("id")
            val legacyContractId=item.optLong("contractorId")
            val contractorId=contractorIdsByLegacyContract[legacyContractId]?:continue
            val date=item.optString("date")
            val paidAt=runCatching{SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).parse(date)?.time}.getOrNull()?:legacyPaymentId
            runCatching{dao.insertPaymentIfAbsent(FinancePaymentEntity(
                id="legacy-payment-${legacyPaymentId}",organizationId=organizationId,projectId=key,
                contractId="legacy-contract-${legacyContractId}",contractorId=contractorId,
                amount=item.optLong("amount").coerceAtLeast(0L),currency="IRR",note=item.optString("note"),
                receiptUri=null,approvalState="LEGACY_LOCAL_UNVERIFIED",createdBy="local-legacy-import",
                createdAt=paidAt,updatedAt=paidAt
            ))}
        }
        val roomContractors=dao.contractors(organizationId,key)
        val roomMapped=roomContractors.map{entity->
            val bank=dao.bankAccountsForContractor(organizationId,key,entity.id)
            DirectoryContractor(
                id=entity.id,name=entity.name,trade=entity.trade,phone=entity.phone.orEmpty(),
                ibanHash=bank.firstOrNull{it.identifierType=="IBAN"}?.identifierDigest.orEmpty(),
                cardHash=bank.firstOrNull{it.identifierType=="CARD"}?.identifierDigest.orEmpty(),
                accountHash=bank.firstOrNull{it.identifierType=="ACCOUNT"}?.identifierDigest.orEmpty(),
                ibanLast4=bank.firstOrNull{it.identifierType=="IBAN"}?.last4.orEmpty(),
                cardLast4=bank.firstOrNull{it.identifierType=="CARD"}?.last4.orEmpty(),
                accountLast4=bank.firstOrNull{it.identifierType=="ACCOUNT"}?.last4.orEmpty(),
                createdAt=entity.createdAt,personnelType=entity.personnelType
            )
        }
        val merged=(contractors+roomMapped).distinctBy{it.id}
        if(merged.size!=contractors.size) saveContractors(merged)
        contractors.forEach{item->runCatching{persistContractor(item)}}
        receipts.forEach{r->
            if(dao.receiptById(organizationId,key,r.id)==null){
                val parsedDate=runCatching{SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(r.date)?.time}.getOrNull()?:r.createdAt
                runCatching{dao.insertReceipt(FinanceContractorReceiptEntity(
                    id=r.id,organizationId=organizationId,projectId=key,contractorId=r.contractorId,
                    contractId=r.contractId,paymentId=r.paymentId,category=r.category,amountRial=r.amountRial,
                    receiptDate=parsedDate,description=r.note,attachmentPath=r.filePath,
                    attachmentName=r.fileName,reviewState="DRAFT_REVIEW",createdAt=r.createdAt
                ))}
            }
        }
        isLoading=false
    }

    var name by remember{mutableStateOf("")};var trade by remember{mutableStateOf("")}
    var personnelType by remember{mutableStateOf("CRAFTSMAN")}
    var phone by remember{mutableStateOf("")};var iban by remember{mutableStateOf("")}
    var card by remember{mutableStateOf("")};var account by remember{mutableStateOf("")}
    var query by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf<DirectoryContractor?>(null)}
    var pendingSelection by remember{mutableStateOf<DirectoryContractor?>(null)}
    var duplicate by remember{mutableStateOf<DirectoryContractor?>(null)}
    var pending by remember{mutableStateOf<DirectoryContractor?>(null)}
    var category by remember{mutableStateOf("دستمزد")};var amount by remember{mutableStateOf("")}
    var date by remember{mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis()))}
    var note by remember{mutableStateOf("")};var filePath by remember{mutableStateOf("")}
    var fileName by remember{mutableStateOf("")};var receiptFilter by remember{mutableStateOf("همه")}
    var receiptContractId by remember{mutableStateOf("")}
    var savingReceipt by remember{mutableStateOf(false)}
    var receiptToMatch by remember{mutableStateOf<FinanceContractorReceiptEntity?>(null)}
    var paymentToMatchId by remember{mutableStateOf("")}

    val contractPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
        if(uri!=null){
            val result=runCatching{
                val dir=File(context.filesDir,"contracts/"+selectedProjectKey).apply{mkdirs()}
                val mime=context.contentResolver.getType(uri).orEmpty()
                val ext=when{mime.contains("pdf")->".pdf";mime.contains("png")->".png";mime.contains("jpeg")||mime.contains("jpg")->".jpg";mime.contains("webp")->".webp";else->throw IllegalArgumentException("فقط PDF یا تصویر قرارداد مجاز است.")}
                val target=File(dir,"contract-"+UUID.randomUUID()+ext)
                context.contentResolver.openInputStream(uri)!!.use{input->target.outputStream().use{output->input.copyTo(output)}}
                target.relativeTo(context.filesDir).invariantSeparatorsPath to target.name
            }
            if(result.isSuccess){contractDocPath=result.getOrThrow().first;contractDocName=result.getOrThrow().second;message="نسخه قرارداد در فضای خصوصی برنامه ذخیره شد."}
            else message="ذخیره نسخه قرارداد ناموفق بود."
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
        if(uri!=null){
            val result=runCatching{
                val dir=File(context.filesDir,"contractor-receipts/"+selectedProjectKey).apply{mkdirs()}
                val mime=context.contentResolver.getType(uri).orEmpty()
                val ext=when { mime.contains("pdf") -> ".pdf"; mime.contains("png") -> ".png"; mime.contains("webp") -> ".webp"; mime.contains("jpeg") || mime.contains("jpg") -> ".jpg"; else -> throw IllegalArgumentException("فرمت فایل پشتیبانی نمی‌شود.") }
                val target=File(dir,"receipt-"+UUID.randomUUID()+ext)
                context.contentResolver.openInputStream(uri)!!.use{input->target.outputStream().use{output->input.copyTo(output)}}
                target.relativeTo(context.filesDir).invariantSeparatorsPath to target.name
            }
            if(result.isSuccess){filePath=result.getOrThrow().first;fileName=result.getOrThrow().second;message="فیش در فضای خصوصی برنامه کپی شد."}
            else message="ذخیره فایل فیش ناموفق بود."
        }
    }

    val normalizedQuery=directoryDigits(query).trim()
    val queryText=directorySearchText(query)
    val queryHash=remember(normalizedQuery){ if(normalizedQuery.length>=8) directoryHash(context,normalizedQuery) else "" }
    val found=remember(displayContractors,queryText,normalizedQuery,queryHash,searchExecuted){
        if(!searchExecuted) emptyList() else displayContractors.mapNotNull{c->
            val exactBankMatch=queryHash.isNotBlank() && queryHash in listOf(c.ibanHash,c.cardHash,c.accountHash)
            val lastFourMatch=normalizedQuery.length==4 && normalizedQuery.all(Char::isDigit) &&
                normalizedQuery in listOf(c.ibanLast4,c.cardLast4,c.accountLast4)
            val phoneDigits=directoryDigits(c.phone)
            val nameMatch=queryText.isNotBlank() && directorySearchText(c.name).contains(queryText)
            val tradeMatch=queryText.isNotBlank() && directorySearchText(c.trade).contains(queryText)
            val phoneMatch=normalizedQuery.length>=4 && phoneDigits.contains(normalizedQuery)
            val matches=queryText.isBlank() || exactBankMatch || lastFourMatch || nameMatch || tradeMatch || phoneMatch
            if(!matches) null else c to when{
                exactBankMatch->0
                lastFourMatch->1
                nameMatch->2
                phoneMatch->3
                tradeMatch->4
                else->5
            }
        }.sortedWith(compareBy<Pair<DirectoryContractor,Int>>{it.second}.thenBy{it.first.name.lowercase(Locale.ROOT)})
            .map{it.first}
    }

    Scaffold(topBar={TopAppBar(title={Text("دفتر استادکاران پروژه")},navigationIcon={TextButton(onClick=onBack){Text("بازگشت")}})}){pad->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
            item{Card{Column(Modifier.fillMaxWidth().padding(12.dp)){
                Text("پروژه فعال و محل ذخیره تمام فیش‌ها و پرونده استادکاران: "+project,style=MaterialTheme.typography.titleLarge)
                Text("ثبت و جست‌وجو در پروژه جاری یا همه پروژه‌های این سازمان انجام می‌شود.")
                Text("شماره کامل بانکی ذخیره نمی‌شود؛ برای جست‌وجو، اثرانگشت HMAC مبتنی بر کلید Android Keystore و چهار رقم آخر نگهداری می‌شود.",style=MaterialTheme.typography.bodySmall)
            }}}
            item{
                Text("تعریف استادکار",style=MaterialTheme.typography.titleMedium)
                OutlinedTextField(name,{name=it},label={Text("نام استادکار / کارگر / شرکت")},modifier=Modifier.fillMaxWidth())
                Text("نوع همکار")
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    FilterChip(selected=personnelType=="CRAFTSMAN",onClick={personnelType="CRAFTSMAN"},label={Text("استادکار")})
                    FilterChip(selected=personnelType=="WORKER",onClick={personnelType="WORKER"},label={Text("کارگر")})
                    FilterChip(selected=personnelType=="COMPANY",onClick={personnelType="COMPANY"},label={Text("شرکت")})
                    FilterChip(selected=personnelType=="SUPPLIER",onClick={personnelType="SUPPLIER"},label={Text("تأمین‌کننده")})
                    FilterChip(selected=personnelType=="OTHER",onClick={personnelType="OTHER"},label={Text("سایر")})
                }
                OutlinedTextField(trade,{trade=it},label={Text("تخصص / نوع کار")},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(phone,{phone=it},label={Text("شماره تماس اختیاری")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),modifier=Modifier.fillMaxWidth())
                OutlinedTextField(iban,{iban=it},label={Text("شماره شبا")},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(card,{card=it},label={Text("شماره کارت")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                OutlinedTextField(account,{account=it},label={Text("شماره حساب")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    val item=DirectoryContractor(UUID.randomUUID().toString(),name.trim(),trade.trim(),phone.trim(),
                        directoryHash(context,iban),directoryHash(context,card),directoryHash(context,account),
                        directoryDigits(iban).takeLast(4),directoryDigits(card).takeLast(4),
                        directoryDigits(account).takeLast(4),System.currentTimeMillis(),personnelType)
                    if(isLoading) message="در حال بارگذاری پرونده‌های همین پروژه هستیم."
                    else if(item.name.isBlank()||item.trade.isBlank())message="نام و تخصص الزامی است."
                    else if(!validIranianIban(iban))message="شماره شبا معتبر نیست؛ باید با IR شروع شود و رقم کنترل آن صحیح باشد."
                    else if(!validCardNumber(card))message="شماره کارت باید ۱۶ رقم معتبر با رقم کنترل صحیح باشد."
                    else if(account.isNotBlank() && (directoryDigits(account).length !in 6..20 || !directoryDigits(account).all(Char::isDigit)))message="شماره حساب باید فقط شامل ۶ تا ۲۰ رقم باشد."
                    else if(phone.isNotBlank() && (directoryDigits(phone).length !in 8..15 || !directoryDigits(phone).all(Char::isDigit)))message="شماره تماس باید بین ۸ تا ۱۵ رقم باشد."
                    else{
                        val match=contractors.firstOrNull{old->
                            (item.ibanHash.isNotBlank()&&old.ibanHash==item.ibanHash)||
                            (item.cardHash.isNotBlank()&&old.cardHash==item.cardHash)||
                            (item.accountHash.isNotBlank()&&old.accountHash==item.accountHash)
                        }
                        if(match!=null){duplicate=match;pending=item}
                        else{saveContractors(contractors+item);name="";trade="";personnelType="CRAFTSMAN";phone="";iban="";card="";account="";message="فرد در همین پروژه ثبت شد."}
                    }
                },enabled=!isLoading,modifier=Modifier.fillMaxWidth()){Text(if(isLoading)"در حال بارگذاری..." else "بررسی و ثبت استادکار")}
                Text("در صورت تطبیق شماره بانکی، قبل از ثبت، پرونده مشابه برای تأیید نمایش داده می‌شود.",style=MaterialTheme.typography.bodySmall)
            }
            item{
                HorizontalDivider();Text("جست‌وجوی استادکار و سوابق مالی",style=MaterialTheme.typography.titleMedium)
                OutlinedTextField(query,{query=it;searchExecuted=false},label={Text("نام، تخصص، تماس، شماره کارت، شبا یا حساب")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Text,autoCorrectEnabled=false,imeAction=ImeAction.Search),modifier=Modifier.fillMaxWidth(),enabled=!isLoading)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    FilterChip(selected=!searchAllProjects,onClick={searchAllProjects=false;searchExecuted=false},label={Text("فقط این پروژه")})
                    FilterChip(selected=searchAllProjects,onClick={searchAllProjects=true;searchExecuted=false},label={Text("همه پروژه‌ها")})
                }
                Button(onClick={
                    scope.launch{
                        val raw=query.trim()
                        if(raw.isBlank()){displayContractors=emptyList();paymentSearchResults=emptyList();resultProjectKeys=emptyMap();searchExecuted=false;message="برای جست‌وجو نام یا شماره وارد کنید."}
                        else{
                            val dao=database.finance()
                            val digits=directoryDigits(raw)
                            val textQuery=directorySearchText(raw)
                            val digest=if(digits.length>=8) runCatching{directoryHash(context,digits)}.getOrDefault("") else ""
                            val entities=if(searchAllProjects) dao.allContractorsInOrganization(organizationId) else dao.contractors(organizationId,key)
                            val matched=entities.mapNotNull{entity->
                                val bank=dao.bankAccountsForContractor(organizationId,entity.projectId,entity.id)
                                val exactBank=digest.isNotBlank() && bank.any{it.identifierDigest==digest}
                                val last4=digits.length==4 && bank.any{it.last4==digits}
                                val nameMatch=textQuery.isNotBlank() && directorySearchText(entity.name).contains(textQuery)
                                val tradeMatch=textQuery.isNotBlank() && directorySearchText(entity.trade).contains(textQuery)
                                val phoneMatch=digits.length>=4 && directoryDigits(entity.phone.orEmpty()).contains(digits)
                                if(exactBank||last4||nameMatch||tradeMatch||phoneMatch)
                                    DirectoryContractor(entity.id,entity.name,entity.trade,entity.phone.orEmpty(),
                                        bank.firstOrNull{it.identifierType=="IBAN"}?.identifierDigest.orEmpty(),
                                        bank.firstOrNull{it.identifierType=="CARD"}?.identifierDigest.orEmpty(),
                                        bank.firstOrNull{it.identifierType=="ACCOUNT"}?.identifierDigest.orEmpty(),
                                        bank.firstOrNull{it.identifierType=="IBAN"}?.last4.orEmpty(),
                                        bank.firstOrNull{it.identifierType=="CARD"}?.last4.orEmpty(),
                                        bank.firstOrNull{it.identifierType=="ACCOUNT"}?.last4.orEmpty(),entity.createdAt,entity.personnelType
                                    ).let{Triple(it,entity.projectId,database.projects().findByIdForOrganization(entity.projectId,organizationId)?.name ?: "پروژه نامشخص")}
                                else null
                            }.sortedWith(compareBy<Triple<DirectoryContractor,String,String>>{it.first.name.lowercase(Locale.ROOT)})
                            displayContractors=matched.map{it.first}
                            resultProjectKeys=matched.associate{it.first.id to it.second}
                            resultProjectNames=matched.associate{it.first.id to it.third}
                            val paymentRows=dao.searchPayments(
                                organizationId,if(searchAllProjects) null else key,textQuery,
                                digest,if(digits.length==4) digits else "",200
                            )
                            paymentSearchResults=paymentRows.mapNotNull{payment->
                                dao.contractorById(organizationId,payment.projectId,payment.contractorId)?.let{payment to it.name}
                            }
                            searchExecuted=true
                            message="جست‌وجو انجام شد؛ ${matched.size} همکار و ${paymentSearchResults.size} سابقه پرداخت پیدا شد."
                        }
                    }
                },enabled=!isLoading,modifier=Modifier.fillMaxWidth()){Text("اجرای جست‌وجو")}
                Text(if(searchExecuted)"تعداد همکاران: "+found.size+" | پرداخت‌ها: "+paymentSearchResults.size else "برای دیدن نتیجه، دکمه اجرای جست‌وجو را بزنید.")
                if(paymentSearchResults.isNotEmpty()){
                    HorizontalDivider()
                    Text("پرداخت‌های پیدا شده",style=MaterialTheme.typography.titleSmall)
                    paymentSearchResults.forEach{(payment,personName)->
                        Card{
                            Column(Modifier.fillMaxWidth().padding(9.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                Text(personName+" | "+directoryMoneyText(payment.amount),style=MaterialTheme.typography.titleSmall)
                                Text("تاریخ ثبت: "+directoryJalaliDateTime(payment.createdAt)+" | وضعیت: "+payment.approvalState)
                                Text("روش: "+when(payment.paymentMethod){"CASH"->"نقدی";"CARD_TO_CARD"->"کارت‌به‌کارت";"BANK_TRANSFER"->"واریز بانکی";"CHEQUE"->"چک";else->payment.paymentMethod}+
                                    " | پیگیری: "+(payment.referenceNumber?: "—")+
                                    " | چک: "+(payment.chequeNumber?: "—")+
                                    " | مقصد •••• "+(payment.destinationIdentifierLast4?: "—"))
                            }
                        }
                    }
                }
            }
            items(found,key={it.id}){c->
                Card{Column(Modifier.fillMaxWidth().padding(11.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(c.name,style=MaterialTheme.typography.titleMedium);Text(c.trade+"  "+c.phone)
                    if(searchAllProjects) Text("پروژه: "+(resultProjectNames[c.id]?: "نامشخص"),style=MaterialTheme.typography.bodySmall)
                    Text("نوع: "+when(c.personnelType){"WORKER"->"کارگر";"COMPANY"->"شرکت";"SUPPLIER"->"تأمین‌کننده";"OTHER"->"سایر";else->"استادکار"},style=MaterialTheme.typography.bodySmall)
                    val ids=listOf(if(c.ibanLast4.isNotBlank())"شبا •••• "+c.ibanLast4 else "",
                        if(c.cardLast4.isNotBlank())"کارت •••• "+c.cardLast4 else "",
                        if(c.accountLast4.isNotBlank())"حساب •••• "+c.accountLast4 else "").filter{it.isNotBlank()}
                    if(ids.isNotEmpty())Text(ids.joinToString(" | "),style=MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Button(onClick={pendingSelection=c}){Text("ثبت فیش")}
                        OutlinedButton(onClick={pendingSelection=c}){Text("فیش‌های این استادکار")}
                    }
                }}
            }
            selected?.let{c->
                item{
                    Card{Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                        Text("پرونده مالی استادکار: "+c.name,style=MaterialTheme.typography.titleMedium)
                        val contractTotalSummary = linkedContracts.filter { it.currency == "IRR" }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.totalAmount) }
                        val approvedPaymentSummary = linkedPayments.filter { it.currency == "IRR" && it.approvalState in setOf("APPROVED", "PAID") }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.amount) }
                        val legacyPaymentSummary = linkedPayments.filter { it.currency == "IRR" && it.approvalState == "LEGACY_LOCAL_UNVERIFIED" }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.amount) }
                        val draftReceiptSummary = linkedReceipts.filter { it.reviewState == "DRAFT_REVIEW" }.fold(BigInteger.ZERO) { sum, item -> sum + BigInteger.valueOf(item.amountRial) }
                        Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant),shape=MaterialTheme.shapes.large) {
                            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text("خلاصه گردش حساب",style=MaterialTheme.typography.titleSmall)
                                Text("مجموع قراردادها: "+String.format(Locale.US,"%,d",contractTotalSummary)+" ریال")
                                Text("پرداخت تأییدشده: "+String.format(Locale.US,"%,d",approvedPaymentSummary)+" ریال")
                                Text("مانده بر اساس پرداخت تأییدشده: "+String.format(Locale.US,"%,d",contractTotalSummary-approvedPaymentSummary)+" ریال")
                                Text("سوابق قدیمی تأییدنشده: "+String.format(Locale.US,"%,d",legacyPaymentSummary)+" ریال")
                                Text("فیش‌های پیش‌نویس (جدا از پرداخت): "+String.format(Locale.US,"%,d",draftReceiptSummary)+" ریال")
                                Text("فیش‌های پیش‌نویس در مانده قطعی کسر نمی‌شوند.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text("ثبت قرارداد و نسخه‌های آن",style=MaterialTheme.typography.titleSmall)
                        OutlinedTextField(contractTitle,{contractTitle=it},label={Text("عنوان قرارداد / موضوع کار")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(contractAmount,{contractAmount=it},label={Text("مبلغ کل قرارداد به ریال")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(contractDescription,{contractDescription=it},label={Text("شرح، شرایط و توضیحات قرارداد")},modifier=Modifier.fillMaxWidth())
                        Text("ساخت پیش‌نویس قرارداد قابل ویرایش و چاپ",style=MaterialTheme.typography.titleSmall)
                        OutlinedTextField(draftEmployer,{draftEmployer=it},label={Text("نام کارفرما / طرف اول")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(draftScope,{draftScope=it},label={Text("شرح دقیق موضوع و محدوده کار")},modifier=Modifier.fillMaxWidth(),minLines=2)
                        OutlinedTextField(draftStartDate,{draftStartDate=it},label={Text("تاریخ شروع شمسی YYYY/MM/DD")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(draftEndDate,{draftEndDate=it},label={Text("تاریخ پایان / مدت اجرا")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(draftPaymentTerms,{draftPaymentTerms=it},label={Text("مراحل پرداخت، پیش‌پرداخت و صورت‌وضعیت")},modifier=Modifier.fillMaxWidth(),minLines=2)
                        OutlinedTextField(draftObligations,{draftObligations=it},label={Text("تعهدات کارفرما و پیمانکار")},modifier=Modifier.fillMaxWidth(),minLines=2)
                        OutlinedTextField(draftWarranty,{draftWarranty=it},label={Text("ضمانت حسن انجام کار و دوره رفع عیب")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(draftDelayTerms,{draftDelayTerms=it},label={Text("شرایط تأخیر، تمدید و خسارت توافقی")},modifier=Modifier.fillMaxWidth(),minLines=2)
                        OutlinedTextField(draftDeliveryTerms,{draftDeliveryTerms=it},label={Text("تحویل موقت، قطعی و صورت‌جلسه")},modifier=Modifier.fillMaxWidth(),minLines=2)
                        OutlinedTextField(draftDisputeTerms,{draftDisputeTerms=it},label={Text("قانون حاکم و روش حل اختلاف")},modifier=Modifier.fillMaxWidth())
                        Button(onClick={
                            if(contractTitle.isBlank()||draftEmployer.isBlank()||draftScope.isBlank())
                                message="عنوان قرارداد، نام کارفرما و شرح محدوده کار الزامی است."
                            else scope.launch{
                                runCatching{
                                    val now=System.currentTimeMillis()
                                    val contractId=UUID.randomUUID().toString()
                                    val amountValue=directoryMoney(contractAmount)?:0L
                                    val draftText="""پیش‌نویس قرارداد اجرای عملیات ساختمانی
وضعیت: پیش‌نویس ـ فاقد امضا و تأیید نهایی

۱) مشخصات طرفین
کارفرما / طرف اول: ${draftEmployer.trim()}
پیمانکار / طرف دوم: ${c.name}
تخصص / موضوع فعالیت پیمانکار: ${c.trade}
پروژه: ${project}

۲) موضوع و محدوده کار
عنوان: ${contractTitle.trim()}
شرح محدوده و اقلام کار: ${draftScope.trim()}

۳) مبلغ و مبنای مالی
مبلغ کل توافقی: ${if(amountValue>0) directoryMoneyText(amountValue) else "در زمان توافق تکمیل شود"}
واحد پول: ریال
شرح و شرایط مالی تکمیلی: ${contractDescription.trim().ifBlank{"تکمیل شود"}}

۴) مدت و برنامه اجرا
تاریخ شروع: ${draftStartDate.trim().ifBlank{"تکمیل شود"}}
تاریخ پایان / مدت: ${draftEndDate.trim().ifBlank{"تکمیل شود"}}
تمدید مدت فقط با توافق کتبی طرفین و ثبت علت و مدت تمدید معتبر است.

۵) مراحل پرداخت و صورت‌وضعیت
${draftPaymentTerms.trim().ifBlank{"مراحل، درصدها، مدارک لازم و زمان پرداخت باید پیش از امضا دقیقاً تکمیل شود."}}
هر پرداخت باید با رسید و ارجاع به مرحله یا صورت‌وضعیت مربوط ثبت شود. ثبت در نرم‌افزار به‌تنهایی دلیل انتقال وجه نیست.

۶) تعهدات طرفین
${draftObligations.trim().ifBlank{"تعهدات اختصاصی کارفرما و پیمانکار، تأمین مصالح، ابزار، نیروی انسانی، ایمنی و دسترسی کارگاه باید تکمیل شود."}}

۷) کیفیت، ضمانت و رفع عیب
${draftWarranty.trim().ifBlank{"معیارهای پذیرش، مدت ضمانت و مهلت رفع عیب باید با توافق طرفین تعیین شود."}}

۸) تأخیر، تغییرکار و توقف
${draftDelayTerms.trim().ifBlank{"نحوه اعلام تأخیر، موارد مجاز تمدید، خسارت احتمالی و فرآیند دستورکار اضافی باید پیش از امضا مشخص شود."}}
هر تغییر در مقدار، نقشه، مشخصات یا مبلغ کار باید با دستورکار/الحاقیه مکتوب و تأیید طرفین ثبت شود.

۹) تحویل و تسویه
${draftDeliveryTerms.trim().ifBlank{"شرایط تحویل موقت، فهرست نواقص، مهلت رفع عیب، تحویل قطعی و تسویه نهایی تکمیل شود."}}

۱۰) فسخ، اختلاف و قانون حاکم
${draftDisputeTerms.trim().ifBlank{"موارد فسخ، اخطار و مهلت رفع تخلف، مرجع حل اختلاف و قانون حاکم باید با توجه به محل پروژه و توافق طرفین درج شود."}}

۱۱) پیوست‌ها و نسخ
نقشه‌ها، مشخصات فنی، برنامه زمان‌بندی، فهرست مقادیر، دستورکارها و صورت‌جلسات مورد توافق جزء پیوست‌های قرارداد خواهند بود.
این متن صرفاً الگوی اولیه است. تمام قسمت‌های خالی باید تکمیل و متن با قوانین محل پروژه و نظر مشاور حقوقی بررسی شود.
امضای کارفرما:                         امضای پیمانکار:
نام و تاریخ:                            نام و تاریخ:
"""
                                    val dir=File(context.filesDir,"contracts/"+selectedProjectKey).apply{mkdirs()}
                                    val file=File(dir,"draft-contract-"+contractId+".txt")
                                    file.writeText(draftText,Charsets.UTF_8)
                                    draftExportContent=draftText
                                    draftExportLauncher.launch("پیش‌نویس-قرارداد-"+contractId.take(8)+".txt")
                                    database.finance().insertContract(FinanceContractEntity(
                                        id=contractId,organizationId=organizationId,projectId=selectedProjectKey,
                                        contractorId=c.id,title=contractTitle.trim(),totalAmount=amountValue,currency="IRR",
                                        status="DRAFT",startDate=null,endDate=null,createdAt=now,updatedAt=now
                                    ))
                                    database.finance().insertContractDocument(FinanceContractDocumentEntity(
                                        id=UUID.randomUUID().toString(),organizationId=organizationId,projectId=selectedProjectKey,
                                        contractId=contractId,version=1,documentPath=file.relativeTo(context.filesDir).invariantSeparatorsPath,
                                        documentName=file.name,description="پیش‌نویس متنی تولیدشده در برنامه؛ نیازمند تکمیل و بازبینی حقوقی",createdAt=now
                                    ))
                                    refreshLinkedRecords(c.id,selectedProjectKey)
                                    contractTitle="";contractAmount="";contractDescription=""
                                    draftEmployer="";draftScope="";draftStartDate="";draftEndDate=""
                                    draftPaymentTerms="";draftObligations="";draftWarranty="";draftDelayTerms=""
                                    draftDeliveryTerms="";draftDisputeTerms=""
                                    message="پیش‌نویس قرارداد در پرونده استادکار و پروژه ذخیره شد؛ وضعیت آن DRAFT است."
                                }.onFailure{message="ساخت پیش‌نویس قرارداد ناموفق بود: ${it.message}"}
                            }
                        },modifier=Modifier.fillMaxWidth()){Text("تولید و ذخیره پیش‌نویس قرارداد")}
                        Text("پیش‌نویس به‌صورت فایل متنی در پرونده قرارداد ذخیره می‌شود. مبلغ خالی با صفر ثبت می‌شود و باید پیش از امضا تکمیل شود.",style=MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick={contractPicker.launch(arrayOf("application/pdf","image/*"))},modifier=Modifier.fillMaxWidth()){Text(if(contractDocName.isBlank())"افزودن فایل نسخه قرارداد (PDF/عکس)" else "نسخه انتخاب‌شده: "+contractDocName)}
                        Button(onClick={
                            val total=directoryMoney(contractAmount)
                            if(contractTitle.isBlank()||total==null) message="عنوان و مبلغ معتبر قرارداد الزامی است."
                            else if(contractDocPath.isBlank()) message="برای ثبت نسخه قرارداد، فایل PDF یا تصویر آن را انتخاب کنید."
                            else scope.launch{
                                runCatching{
                                    val now=System.currentTimeMillis()
                                    val contractId=UUID.randomUUID().toString()
                                    database.finance().insertContract(FinanceContractEntity(
                                        id=contractId,organizationId=organizationId,projectId=selectedProjectKey,
                                        contractorId=c.id,title=contractTitle.trim(),totalAmount=total,currency="IRR",
                                        status="DRAFT",startDate=null,endDate=null,createdAt=now,updatedAt=now
                                    ))
                                    database.finance().insertContractDocument(FinanceContractDocumentEntity(
                                        id=UUID.randomUUID().toString(),organizationId=organizationId,projectId=selectedProjectKey,
                                        contractId=contractId,version=1,documentPath=contractDocPath,documentName=contractDocName,
                                        description=contractDescription.trim(),createdAt=now
                                    ))
                                    refreshLinkedRecords(c.id,selectedProjectKey)
                                    contractTitle="";contractAmount="";contractDescription="";contractDocPath="";contractDocName=""
                                    message="پیش‌نویس قرارداد و نسخه اول فایل آن ثبت شد."
                                }.onFailure{message="ثبت قرارداد ناموفق بود: ${it.message}"}
                            }
                        },modifier=Modifier.fillMaxWidth()){Text("ثبت قرارداد و نسخه اول")}
                        linkedContracts.forEach{contract->
                            Text("قرارداد: "+contract.title+" | "+directoryMoneyText(contract.totalAmount)+" | "+contract.status)
                            linkedContractDocuments[contract.id].orEmpty().forEach{doc->
                                Text("نسخه ${doc.version}: ${doc.documentName} — ${doc.description}",style=MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(onClick={
                                if(contractDocPath.isBlank()) message="ابتدا فایل نسخه جدید قرارداد را انتخاب کنید."
                                else scope.launch{
                                    runCatching{
                                        val docs=database.finance().contractDocuments(organizationId,selectedProjectKey,contract.id)
                                        val now=System.currentTimeMillis()
                                        database.finance().insertContractDocument(FinanceContractDocumentEntity(
                                            id=UUID.randomUUID().toString(),organizationId=organizationId,projectId=selectedProjectKey,
                                            contractId=contract.id,version=(docs.maxOfOrNull{it.version}?:0)+1,
                                            documentPath=contractDocPath,documentName=contractDocName,
                                            description=contractDescription.trim(),createdAt=now
                                        ))
                                        refreshLinkedRecords(c.id,selectedProjectKey)
                                        contractDocPath="";contractDocName="";contractDescription=""
                                        message="نسخه جدید قرارداد به سوابق قبلی اضافه شد؛ نسخه‌های قبلی حفظ شدند."
                                    }.onFailure{message="ثبت نسخه جدید ناموفق بود: ${it.message}"}
                                }
                            }){Text("افزودن نسخه بعدی قرارداد")}

                        }
                        HorizontalDivider()
                        Text("ثبت مرحله پرداخت",style=MaterialTheme.typography.titleSmall)
                        if(linkedContracts.isNotEmpty()){
                            linkedContracts.forEach{contract->
                                FilterChip(selected=paymentContractId==contract.id,onClick={paymentContractId=contract.id},label={Text(contract.title.take(24))})
                            }
                        }
                        Text("پروژه فعال: $project")
                        OutlinedTextField(paymentRecorder,{paymentRecorder=it},label={Text("نام ثبت‌کننده پرداخت (اجباری)")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(paymentAmount,{paymentAmount=SazehbanFormat.normalizeDigits(it)},label={Text("مبلغ پرداخت به ریال")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                        Text("روش پرداخت")
                        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                            FilterChip(selected=paymentMethod=="CASH",onClick={paymentMethod="CASH"},label={Text("نقدی")})
                            FilterChip(selected=paymentMethod=="CARD_TO_CARD",onClick={paymentMethod="CARD_TO_CARD"},label={Text("کارت‌به‌کارت")})
                            FilterChip(selected=paymentMethod=="BANK_TRANSFER",onClick={paymentMethod="BANK_TRANSFER"},label={Text("واریز بانکی")})
                            FilterChip(selected=paymentMethod=="CHEQUE",onClick={paymentMethod="CHEQUE"},label={Text("چک")})
                        }
                        if(paymentMethod=="CARD_TO_CARD" || paymentMethod=="BANK_TRANSFER"){
                            OutlinedTextField(paymentBankName,{paymentBankName=it},label={Text("نام بانک")},modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(paymentAccountHolder,{paymentAccountHolder=it},label={Text("نام صاحب حساب مقصد")},modifier=Modifier.fillMaxWidth())
                            Text("نوع شناسه حساب مقصد")
                            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                FilterChip(selected=paymentIdentifierType=="CARD",onClick={paymentIdentifierType="CARD"},label={Text("کارت")})
                                FilterChip(selected=paymentIdentifierType=="IBAN",onClick={paymentIdentifierType="IBAN"},label={Text("شبا")})
                                FilterChip(selected=paymentIdentifierType=="ACCOUNT",onClick={paymentIdentifierType="ACCOUNT"},label={Text("حساب")})
                            }
                            OutlinedTextField(paymentDestinationIdentifier,{paymentDestinationIdentifier=it},label={Text("شماره کارت / شبا / حساب مقصد")},modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Text,autoCorrectEnabled=false))
                            OutlinedTextField(paymentSourceIdentifier,{paymentSourceIdentifier=it},label={Text("شناسه حساب مبدأ (اختیاری؛ فقط اثرانگشت ذخیره می‌شود)")},modifier=Modifier.fillMaxWidth())
                        }
                        OutlinedTextField(paymentReference,{paymentReference=it},label={Text("شماره پیگیری بانکی / رسید (اختیاری)")},modifier=Modifier.fillMaxWidth())
                        if(paymentMethod=="CHEQUE"){
                            OutlinedTextField(chequeNumber,{chequeNumber=it},label={Text("شماره چک / شناسه صیادی")},modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(paymentBankName,{paymentBankName=it},label={Text("نام بانک چک")},modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(chequeIssueDate,{chequeIssueDate=it},label={Text("تاریخ صدور چک شمسی YYYY/MM/DD")},modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(chequeDueDate,{chequeDueDate=it},label={Text("تاریخ سررسید چک شمسی YYYY/MM/DD")},modifier=Modifier.fillMaxWidth())
                        }
                        OutlinedTextField(paymentNote,{paymentNote=it},label={Text("شرح پرداخت")},modifier=Modifier.fillMaxWidth())
                        Button(onClick={
                            val amountValue=directoryMoney(paymentAmount)
                            val chosenContract=linkedContracts.firstOrNull{it.id==paymentContractId}
                            val issue=if(paymentMethod=="CHEQUE"&&chequeIssueDate.isNotBlank()) runCatching{SazehbanFormat.parseDateInputToEpochMillis(chequeIssueDate)}.getOrNull() else null
                            val due=if(paymentMethod=="CHEQUE"&&chequeDueDate.isNotBlank()) runCatching{SazehbanFormat.parseDateInputToEpochMillis(chequeDueDate)}.getOrNull() else null
                            val destinationDigits=directoryDigits(paymentDestinationIdentifier)
                            val sourceDigits=directoryDigits(paymentSourceIdentifier)
                            val destinationValid=when(paymentIdentifierType){
                                "CARD"->validCardNumber(paymentDestinationIdentifier)
                                "IBAN"->validIranianIban(paymentDestinationIdentifier)
                                else->destinationDigits.length in 6..20 && destinationDigits.all(Char::isDigit)
                            }
                            val sourceValid=paymentSourceIdentifier.isBlank() || when(paymentIdentifierType){
                                "CARD"->validCardNumber(paymentSourceIdentifier)
                                "IBAN"->validIranianIban(paymentSourceIdentifier)
                                else->sourceDigits.length in 6..20 && sourceDigits.all(Char::isDigit)
                            }
                            val bankMethod=paymentMethod=="CARD_TO_CARD" || paymentMethod=="BANK_TRANSFER"
                            if(paymentRecorder.isBlank()) message="نام ثبت‌کننده پرداخت الزامی است."
                            else if(chosenContract==null) message="ابتدا قرارداد مربوط به پرداخت را انتخاب کنید."
                            else if(amountValue==null) message="مبلغ پرداخت باید عددی و بیشتر از صفر باشد."
                            else if(paymentMethod=="CHEQUE"&&(chequeNumber.isBlank()||issue==null||due==null||due<issue)) message="برای چک، شماره، تاریخ صدور معتبر و سررسید مساوی یا بعد از صدور الزامی است."
                            else if(paymentMethod=="CARD_TO_CARD"&&paymentIdentifierType!="CARD") message="برای کارت‌به‌کارت، شناسه مقصد باید شماره کارت باشد."
                            else if(bankMethod&&(paymentBankName.isBlank()||paymentAccountHolder.isBlank()||paymentDestinationIdentifier.isBlank()||!destinationValid||!sourceValid)) message="برای انتقال بانکی، نام بانک، صاحب حساب و شناسه مقصد معتبر را وارد کنید؛ شماره مبدأ اختیاری است."
                            else scope.launch{
                                runCatching{
                                    val now=System.currentTimeMillis()
                                    val destinationDigest=if(bankMethod) directoryHash(context,paymentDestinationIdentifier) else null
                                    val sourceDigest=if(bankMethod&&paymentSourceIdentifier.isNotBlank()) directoryHash(context,paymentSourceIdentifier) else null
                                    database.finance().insertPayment(FinancePaymentEntity(
                                        id=UUID.randomUUID().toString(),organizationId=organizationId,projectId=selectedProjectKey,
                                        contractId=chosenContract.id,contractorId=c.id,amount=amountValue,currency="IRR",
                                        note=listOf(paymentNote.trim(), "ثبت‌کننده: ${paymentRecorder.trim()}", "پروژه: $project").filter{it.isNotBlank()}.joinToString(" | "),receiptUri=null,approvalState="DRAFT",
                                        paymentMethod=paymentMethod,referenceNumber=paymentReference.trim().ifBlank{null},
                                        chequeNumber=chequeNumber.trim().ifBlank{null},chequeIssueDate=issue,chequeDueDate=due,
                                        bankName=paymentBankName.trim().ifBlank{null},accountHolder=paymentAccountHolder.trim().ifBlank{null},
                                        sourceIdentifierType=if(sourceDigest!=null) paymentIdentifierType else null,
                                        sourceIdentifierDigest=sourceDigest,sourceIdentifierLast4=if(sourceDigest!=null) sourceDigits.takeLast(4) else null,
                                        destinationIdentifierType=if(destinationDigest!=null) paymentIdentifierType else null,
                                        destinationIdentifierDigest=destinationDigest,destinationIdentifierLast4=if(destinationDigest!=null) destinationDigits.takeLast(4) else null,
                                        paymentDate=null,createdBy="local-user:${paymentRecorder.trim()}",createdAt=now,updatedAt=now
                                    ))
                                    refreshLinkedRecords(c.id,selectedProjectKey)
                                    paymentAmount="";paymentReference="";chequeNumber="";chequeIssueDate="";chequeDueDate=""
                                    paymentBankName="";paymentAccountHolder="";paymentDestinationIdentifier="";paymentSourceIdentifier="";paymentNote="";paymentRecorder=""
                                    message="درخواست پرداخت با اطلاعات بانکی ماسک‌شده به‌صورت پیش‌نویس ثبت شد؛ هنوز پرداخت قطعی یا تأییدشده نیست."
                                }.onFailure{message="ثبت درخواست پرداخت ناموفق بود: ${it.message}"}
                            }
                        },modifier=Modifier.fillMaxWidth()){Text("ثبت درخواست پرداخت")}
                        Text("پرداخت‌ها ابتدا به‌صورت پیش‌نویس ثبت می‌شوند؛ ثبت روش پرداخت به‌تنهایی به معنی انتقال وجه یا تأیید نهایی نیست.",style=MaterialTheme.typography.bodySmall)
                        Text("شناسه پروژه: "+selectedProjectKey,style=MaterialTheme.typography.bodySmall)
                        val contractTotal=linkedContracts.filter{it.currency=="IRR" && it.status !in setOf("VOID","CANCELLED")}.sumOf{it.totalAmount}
                        val paidTotal=linkedPayments.filter{it.currency=="IRR" && it.approvalState in setOf("APPROVED","PAID")}.sumOf{it.amount}
                        val unverifiedPaidTotal=linkedPayments.filter{it.currency=="IRR" && it.approvalState=="LEGACY_LOCAL_UNVERIFIED"}.sumOf{it.amount}
                        Card { Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text("قراردادهای ثبت‌شده: "+linkedContracts.size)
                            Text("جمع قراردادهای ریالی: "+directoryMoneyText(contractTotal))
                            Text("پرداخت‌های ثبت‌شده در دفتر حسابداری: "+directoryMoneyText(paidTotal))
                            Text("مانده محاسباتی: "+directoryMoneyText((contractTotal-paidTotal).coerceAtLeast(0L)))
                            if(paidTotal>contractTotal) Text("اضافه‌پرداخت ثبت‌شده: "+directoryMoneyText(paidTotal-contractTotal))
                            Text("پرداخت‌های قدیمیِ نیازمند تطبیق: "+directoryMoneyText(unverifiedPaidTotal))
                            Text("فیش‌های مستقل: "+linkedReceipts.size)
                            Text("شماره‌های ثبت‌شده: "+linkedBankAccounts.size)
                            Text("مانده فقط از پرداخت‌های دارای وضعیت تأییدشده محاسبه می‌شود. سوابق قدیمیِ واردشده از حافظه گوشی جداگانه نشان داده می‌شوند و تا تطبیق، پرداخت قطعی محسوب نمی‌شوند.",style=MaterialTheme.typography.bodySmall)
                        }}
                        OutlinedButton(onClick={
                            val chosen=selected
                            if(chosen==null) message="ابتدا پرونده استادکار را انتخاب کنید."
                            else{
                                fun csv(v:String)="\"" + v.replace("\"","\"\"").replace("\r"," ").replace("\n"," ") + "\""
                                fun row(vararg v:String)=v.joinToString(","){csv(it)}
                                val rows=mutableListOf<String>()
                                rows+=row("نوع رکورد","نام همکار","نوع همکار","تخصص","تماس","نوع شناسه بانکی","چهار رقم آخر","عنوان قرارداد","مبلغ ریال","تاریخ","وضعیت","شرح / پیگیری")
                                val reportContractTotal=linkedContracts.filter{it.currency=="IRR"}.fold(BigInteger.ZERO){sum,item->sum+BigInteger.valueOf(item.totalAmount)}
                                val reportApprovedPayments=linkedPayments.filter{it.currency=="IRR"&&it.approvalState in setOf("APPROVED","PAID")}.fold(BigInteger.ZERO){sum,item->sum+BigInteger.valueOf(item.amount)}
                                val reportDraftReceipts=linkedReceipts.filter{it.reviewState=="DRAFT_REVIEW"}.fold(BigInteger.ZERO){sum,item->sum+BigInteger.valueOf(item.amountRial)}
                                rows+=row("خلاصه","","","","","","","مجموع قراردادها",reportContractTotal.toString(),"","محاسباتی","ریال")
                                rows+=row("خلاصه","","","","","","","پرداخت تأییدشده",reportApprovedPayments.toString(),"","APPROVED/PAID","ریال")
                                rows+=row("خلاصه","","","","","","","مانده قطعی محاسباتی",(reportContractTotal-reportApprovedPayments).toString(),"","بدون کسر فیش پیش‌نویس","ریال")
                                rows+=row("خلاصه","","","","","","","فیش‌های پیش‌نویس (جداگانه)",reportDraftReceipts.toString(),"","DRAFT_REVIEW","ریال")
                                rows+=row("مشخصات",chosen.name,when(chosen.personnelType){"WORKER"->"کارگر";"COMPANY"->"شرکت";"SUPPLIER"->"تأمین‌کننده";"OTHER"->"سایر";else->"استادکار"},chosen.trade,chosen.phone,"","","","","","","پروژه: "+project)
                                linkedBankAccounts.forEach{bank->rows+=row("شناسه بانکی",chosen.name,chosen.trade,chosen.phone,bank.identifierType,bank.last4,"","","",if(bank.verifiedByUser)"تأیید کاربر" else "تأییدنشده",bank.bankName.orEmpty())}
                                linkedContracts.forEach{contract->rows+=row("قرارداد",chosen.name,chosen.trade,chosen.phone,"","",contract.title,contract.totalAmount.toString(),"",contract.status,contract.currency)}
                                linkedPayments.forEach{payment->
                                    val title=linkedContracts.firstOrNull{it.id==payment.contractId}?.title.orEmpty()
                                    rows+=row("پرداخت",chosen.name,chosen.trade,chosen.phone,"","",title,payment.amount.toString(),directoryJalaliDateTime(payment.paymentDate?:payment.createdAt),payment.approvalState,
                                        "روش: "+payment.paymentMethod+" | پیگیری: "+(payment.referenceNumber?: "")+
                                        " | بانک: "+(payment.bankName?: "")+" | صاحب حساب: "+(payment.accountHolder?: "")+
                                        " | مقصد: "+(payment.destinationIdentifierType?: "")+" •••• "+(payment.destinationIdentifierLast4?: "")+
                                        " | مبدأ: "+(payment.sourceIdentifierType?: "")+" •••• "+(payment.sourceIdentifierLast4?: "")+
                                        " | شماره چک: "+(payment.chequeNumber?: "")+
                                        " | صدور: "+(payment.chequeIssueDate?.let{directoryJalaliDateTime(it,false)}?: "")+
                                        " | سررسید: "+(payment.chequeDueDate?.let{directoryJalaliDateTime(it,false)}?: "")+" | "+payment.note)
                                }
                                linkedReceipts.forEach{receipt->
                                    rows+=row("فیش",chosen.name,chosen.trade,chosen.phone,"","",linkedContracts.firstOrNull{it.id==receipt.contractId}?.title.orEmpty(),receipt.amountRial.toString(),SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date(receipt.receiptDate)),receipt.reviewState,receipt.category+" - "+receipt.description+" - "+receipt.attachmentName)
                                }
                                receipts.filter{it.contractorId==chosen.id}.forEach{receipt->
                                    if(linkedReceipts.none{it.id==receipt.id}) rows+=row("فیش محلی",chosen.name,chosen.trade,chosen.phone,"","",linkedContracts.firstOrNull{it.id==receipt.contractId}?.title.orEmpty(),receipt.amountRial.toString(),receipt.date,"DRAFT_REVIEW",receipt.category+" - "+receipt.note+" - "+receipt.fileName)
                                }
                                exportContent="\uFEFF"+rows.joinToString("\n")
                                exportLauncher.launch("sazehban-"+chosen.name.replace(Regex("[^\\p{L}\\p{N}-]"),"_")+"-financial-report.csv")
                            }
                        },modifier=Modifier.fillMaxWidth()){Text("خروجی کامل پرونده مالی (CSV)")}
                        OutlinedButton(onClick={
                            val chosen=selected
                            if(chosen==null) message="ابتدا پرونده استادکار را انتخاب کنید."
                            else printContractorFinancialReport(context,project,
                                FinanceContractorEntity(chosen.id,organizationId,selectedProjectKey,chosen.name,
                                    chosen.name.trim().lowercase(Locale.ROOT),chosen.trade,chosen.phone,System.currentTimeMillis(),
                                    System.currentTimeMillis(),false,chosen.personnelType),
                                linkedContracts,linkedPayments,linkedReceipts)
                        },modifier=Modifier.fillMaxWidth()){Text("چاپ / ذخیره PDF گزارش مالی")}
                        linkedPayments.forEach{payment->
                            val contractTitle=linkedContracts.firstOrNull{it.id==payment.contractId}?.title ?: "بدون عنوان قرارداد"
                            Text("پرداخت: "+directoryMoneyText(payment.amount)+" | "+directoryJalaliDateTime(payment.createdAt)+" | "+payment.approvalState+" | "+contractTitle,style=MaterialTheme.typography.bodySmall)
                            Text("روش: "+when(payment.paymentMethod){"CASH"->"نقدی";"CARD_TO_CARD"->"کارت‌به‌کارت";"BANK_TRANSFER"->"واریز بانکی";"CHEQUE"->"چک";else->"نامشخص"}+" | پیگیری: "+(payment.referenceNumber?: "—"),style=MaterialTheme.typography.bodySmall)
                            payment.paymentDate?.let{Text("تاریخ پرداخت تأییدشده: "+directoryJalaliDateTime(it),style=MaterialTheme.typography.bodySmall)}
                            payment.chequeNumber?.let{Text("شماره چک: "+it,style=MaterialTheme.typography.bodySmall)}
                            payment.chequeIssueDate?.let{Text("تاریخ صدور چک: "+directoryJalaliDateTime(it,false),style=MaterialTheme.typography.bodySmall)}
                            payment.chequeDueDate?.let{Text("سررسید چک: "+directoryJalaliDateTime(it,false),style=MaterialTheme.typography.bodySmall)}
                            if(payment.bankName!=null) Text("بانک: "+payment.bankName+" | صاحب حساب: "+(payment.accountHolder?: "—")+" | مقصد: "+(payment.destinationIdentifierType?: "—")+" •••• "+(payment.destinationIdentifierLast4?: "—")+" | مبدأ •••• "+(payment.sourceIdentifierLast4?: "—"),style=MaterialTheme.typography.bodySmall)
                            if(payment.note.isNotBlank()) Text("شرح: "+payment.note,style=MaterialTheme.typography.bodySmall)
                        }
                        linkedContracts.forEach{contract->
                            val contractPaid=linkedPayments.filter{it.contractId==contract.id && it.currency=="IRR" && it.approvalState in setOf("APPROVED","PAID")}.sumOf{it.amount}
                            val contractLegacy=linkedPayments.filter{it.contractId==contract.id && it.currency=="IRR" && it.approvalState=="LEGACY_LOCAL_UNVERIFIED"}.sumOf{it.amount}
                            Text(contract.title+" — "+directoryMoneyText(contract.totalAmount)+" | پرداخت تأییدشده: "+directoryMoneyText(contractPaid)+" | سابقه قدیمی: "+directoryMoneyText(contractLegacy),style=MaterialTheme.typography.bodySmall)
                        }
                        Text("ثبت فیش برای استادکار",style=MaterialTheme.typography.titleSmall)
                        Text("این سند، پیش‌نویس محلی برای بررسی است و به معنی انتقال وجه یا تأیید بانکی نیست.",style=MaterialTheme.typography.bodySmall)
                        OutlinedTextField(category,{category=it},label={Text("دسته‌بندی: دستمزد / پیش‌پرداخت / مصالح / تسویه")},modifier=Modifier.fillMaxWidth())
                        Text("اتصال فیش به قرارداد (اختیاری)",style=MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                            FilterChip(selected=receiptContractId.isBlank(),onClick={receiptContractId=""},label={Text("بدون قرارداد")})
                            linkedContracts.forEach{contract->
                                FilterChip(selected=receiptContractId==contract.id,onClick={receiptContractId=contract.id},label={Text(contract.title.take(18))})
                            }
                        }
                        OutlinedTextField(amount,{amount=it},label={Text("مبلغ به ریال")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(date,{date=it},label={Text("تاریخ شمسی YYYY/MM/DD")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(note,{note=it},label={Text("شرح یا شماره پیگیری")},modifier=Modifier.fillMaxWidth())
                        OutlinedButton(onClick={picker.launch(arrayOf("image/*","application/pdf"))},modifier=Modifier.fillMaxWidth()){
                            Text(if(fileName.isBlank())"انتخاب عکس یا PDF فیش" else "فایل: "+fileName)
                        }
                        Button(enabled=!savingReceipt,onClick={
                            val n=directoryMoney(amount)
                            val receiptDate=directoryDateMillis(date)
                            if(n==null)message="مبلغ فیش باید عدد معتبر و بیشتر از صفر باشد."
                            else if(receiptDate==null)message="تاریخ فیش باید به شکل YYYY/MM/DD شمسی یا YYYY-MM-DD میلادی و یک تاریخ واقعی باشد."
                            else if(filePath.isBlank()||fileName.isBlank())message="فایل فیش را انتخاب کنید."
                            else{
                                val r=ContractorReceipt(UUID.randomUUID().toString(),c.id,category.trim().ifBlank{"سایر"},
                                    n,SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date(receiptDate)),note.trim(),filePath,fileName,System.currentTimeMillis(),
                                    receiptContractId.takeIf{it.isNotBlank()},null,project)
                                savingReceipt=true
                                scope.launch{
                                    runCatching{saveReceipts(receipts+r)}
                                        .onSuccess{
                                            message="فیش «${r.fileName}» برای استادکار «${c.name}» در پروژه «${r.projectName}» در دفتر استادکاران و پایگاه داده ثبت شد؛ وضعیت: پیش‌نویس."
                                            amount="";note="";filePath="";fileName=""
                                        }
                                        .onFailure{message="فیش در فهرست محلی پروژه ذخیره شد، اما ثبت آن در دفتر حسابداری کامل نشد. با بازکردن دوباره همین پروژه، انتقال مجدد انجام می‌شود. علت: ${it.message ?: "خطای ذخیره‌سازی"}"}
                                    savingReceipt=false
                                }
                            }
                        },modifier=Modifier.fillMaxWidth()){Text(if(savingReceipt)"در حال ذخیره فیش…" else "ذخیره فیش در پروژه")}
                        TextButton(onClick={selected=null}){Text("بستن")}
                    }}
                }
                val roomOwn=linkedReceipts.map{r->ContractorReceipt(
                    r.id,r.contractorId,r.category,r.amountRial,
                    SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date(r.receiptDate)),
                    r.description,r.attachmentPath,r.attachmentName,r.createdAt,r.contractId,r.paymentId,project
                )}
                val own=(receipts.filter{it.contractorId==c.id}+roomOwn).distinctBy{it.id}
                item{
                    Text("سوابق فیش: "+own.size,style=MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        listOf("همه","دستمزد","پیش‌پرداخت","مصالح","تسویه").forEach{f->
                            FilterChip(selected=receiptFilter==f,onClick={receiptFilter=f},label={Text(f)})
                        }
                    }
                }
                items(own.filter{receiptFilter=="همه"||it.category.contains(receiptFilter)},key={it.id}){r->
                    Card{Column(Modifier.fillMaxWidth().padding(10.dp)){
                        Text(r.category+" — "+directoryMoneyText(r.amountRial))
                        Text("پروژه: "+r.projectName.ifBlank{project})
                        Text(r.date+" • "+r.fileName)
                        r.contractId?.let{id->linkedContracts.firstOrNull{it.id==id}?.let{Text("قرارداد مرتبط: "+it.title)}}
                        if(r.note.isNotBlank())Text(r.note)
                        val roomReceipt = linkedReceipts.firstOrNull { it.id == r.id }
                        val matchingPayments = roomReceipt?.let { receipt ->
                            linkedPayments.filter { payment ->
                                payment.currency == "IRR" && payment.amount == receipt.amountRial &&
                                    payment.approvalState in setOf("APPROVED", "PAID")
                            }
                        }.orEmpty()
                        Text("وضعیت: "+(roomReceipt?.reviewState ?: "DRAFT_REVIEW"),style=MaterialTheme.typography.bodySmall)
                        if (roomReceipt != null && roomReceipt.reviewState in setOf("DRAFT_REVIEW", "REVIEWED") && matchingPayments.isNotEmpty()) {
                            TextButton(onClick = {
                                receiptToMatch = roomReceipt
                                paymentToMatchId = matchingPayments.first().id
                            }) { Text("تطبیق با پرداخت تأییدشده") }
                        }
                    }}
                }
            }
            if(message.isNotBlank())item{Text(message,color=MaterialTheme.colorScheme.primary)}
        }
    }
    if(duplicate!=null&&pending!=null){
        AlertDialog(onDismissRequest={duplicate=null;pending=null},
            title={Text("شماره بانکی مشابه پیدا شد")},
            text={Text("پرونده «"+duplicate!!.name+"» با یکی از شماره‌های واردشده تطبیق دارد. پرونده موجود را انتخاب می‌کنید یا استادکار جداگانه ثبت شود؟")},
            confirmButton={TextButton(onClick={
                pending?.let{saveContractors(contractors+it)}
                duplicate=null;pending=null;name="";trade="";personnelType="CRAFTSMAN";phone="";iban="";card="";account=""
                message="با تأیید شما، پرونده جداگانه ثبت شد."
            }){Text("ثبت جداگانه")}},
            dismissButton={TextButton(onClick={
                selected=duplicate
                duplicate?.let{chosen->scope.launch{refreshLinkedRecords(chosen.id,key)}}
                duplicate=null;pending=null;name="";trade="";personnelType="CRAFTSMAN";phone="";iban="";card="";account=""
                message="پرونده موجود انتخاب شد؛ اطلاعات جدید خودکار ادغام نشد."
            }){Text("انتخاب پرونده موجود")}}
        )
    }
    receiptToMatch?.let { receipt ->
        val candidates = linkedPayments.filter { payment ->
            payment.currency == "IRR" && payment.amount == receipt.amountRial &&
                payment.approvalState in setOf("APPROVED", "PAID")
        }
        AlertDialog(
            onDismissRequest = { receiptToMatch = null; paymentToMatchId = "" },
            title = { Text("تطبیق فیش با پرداخت ثبت‌شده") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("فقط پرداخت‌های تأییدشده با مبلغ دقیقاً برابر نمایش داده می‌شوند. تطبیق، پرداخت جدید ایجاد نمی‌کند.")
                    candidates.forEach { payment ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = paymentToMatchId == payment.id, onClick = { paymentToMatchId = payment.id })
                            Column {
                                Text(directoryMoneyText(payment.amount))
                                Text(directoryJalaliDateTime(payment.paymentDate ?: payment.createdAt) + " • " + payment.approvalState, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = paymentToMatchId.isNotBlank(), onClick = {
                    scope.launch {
                        val result = runCatching {
                            database.finance().linkReceiptToApprovedPayment(receipt.organizationId, receipt.projectId, receipt.contractorId, receipt.id, paymentToMatchId)
                        }
                        if (result.isSuccess && result.getOrDefault(0) == 1) {
                            message = "فیش به پرداخت تأییدشده با مبلغ برابر متصل شد؛ مبلغ دوباره از مانده کسر نشد."
                            refreshLinkedRecords(receipt.contractorId, receipt.projectId)
                        } else {
                            message = "تطبیق انجام نشد؛ وضعیت یا مبلغ پرداخت را دوباره بررسی کنید."
                        }
                        receiptToMatch = null
                        paymentToMatchId = ""
                    }
                }) { Text("تأیید تطبیق") }
            },
            dismissButton = { TextButton(onClick = { receiptToMatch = null; paymentToMatchId = "" }) { Text("انصراف") } }
        )
    }

    if(pendingSelection!=null){
        AlertDialog(
            onDismissRequest={pendingSelection=null},
            title={Text("تأیید نتیجه جست‌وجو")},
            text={Text("آیا استادکار «"+pendingSelection!!.name+"» را تأیید می‌کنید؟ فیش یا سوابق فقط پس از تأیید شما به همین پرونده متصل می‌شوند.")},
            confirmButton={TextButton(onClick={
                val chosen=pendingSelection
                selected=chosen
                if(chosen!=null) scope.launch { refreshLinkedRecords(chosen.id,resultProjectKeys[chosen.id]?:key) }
                amount="";note="";filePath="";fileName="";receiptContractId=""
                pendingSelection=null
            }){Text("تأیید استادکار")}},
            dismissButton={TextButton(onClick={pendingSelection=null}){Text("بازگشت")}}
        )
    }

}
