package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.sazehban.app.data.ProjectOwnerEntity
import ir.sazehban.app.data.ProjectProfileEntity
import ir.sazehban.app.data.ProjectUnitEntity
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Locale

class ProjectWorkspaceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectName = intent.getStringExtra("project_name").orEmpty().trim()
        setContent { SazehbanTheme { ProjectWorkspaceScreen(projectName) } }
    }
}

private data class WorkspaceData(
    val profile: ProjectProfileEntity?,
    val owners: List<ProjectOwnerEntity>,
    val units: List<ProjectUnitEntity>,
    val expenseCount: Int,
    val pendingExpenseCount: Int,
    val expenseTotalsByCurrency: Map<String, Triple<Long, Long, Long>>,
    val purchaseInvoiceCount: Int,
    val pendingPurchaseInvoiceCount: Int,
    val purchaseTotalsByCurrency: Map<String, Triple<Long, Long, Long>>,
    val contractCount: Int,
    val paymentCount: Int
)

@Composable
private fun ProjectWorkspaceScreen(projectName: String) {
    val context = LocalContext.current
    var data by remember(projectName) { mutableStateOf<WorkspaceData?>(null) }
    var loadError by remember(projectName) { mutableStateOf("") }
    var reloadToken by remember(projectName) { mutableStateOf(0) }
    val money = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("fa-IR")) }

    LaunchedEffect(projectName, reloadToken) {
        if (projectName.isBlank()) {
            loadError = "نام پروژه برای بازکردن پرونده مشخص نیست."
            return@LaunchedEffect
        }
        data = null
        loadError = ""
        try {
            data = withContext(Dispatchers.IO) {
                val projectId = MessageDigest.getInstance("SHA-256")
                    .digest(projectName.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                    .take(16).joinToString("") { "%02x".format(it) }
                val db = SazehbanDatabase.get(context)
                val org = "local-default-organization"
                val profileDao = db.projectProfiles()
                val finance = db.finance()
                val accounting = db.projectAccounting()
                val expenses = finance.expenses(org, projectId)
                val contracts = finance.contracts(org, projectId)
                val payments = finance.paymentsForProject(org, projectId)
                val invoices = accounting.invoices(org, projectId)
                val owners = profileDao.owners(org, projectId)
                val units = profileDao.units(org, projectId)
                val approvedExpenses = expenses.filter { it.approvalState == "APPROVED" }
                val expenseTotals = approvedExpenses.groupBy { it.currency.uppercase(Locale.ROOT) }.mapValues { (_, rows) ->
                    val total = rows.sumOf { it.amount.coerceAtLeast(0L) }
                    val paid = rows.sumOf { it.paidAmount.coerceIn(0L, it.amount.coerceAtLeast(0L)) }
                    Triple(total, paid, (total - paid).coerceAtLeast(0L))
                }
                val finalizedInvoices = invoices.filter { it.status in setOf("APPROVED", "PARTIALLY_PAID", "PAID") }
                val purchaseTotals = finalizedInvoices.groupBy { it.currency }.mapValues { (currency, rows) ->
                    val total = rows.sumOf { it.totalMinor.coerceAtLeast(0L) }
                    val schedules = rows.flatMap { accounting.paymentSchedule(org, projectId, it.id) }
                    val paid = schedules.filter { it.status in setOf("PAID", "PARTIALLY_PAID") }.sumOf { it.paidMinor.coerceAtLeast(0L) }
                    val payable = schedules.filter { it.status in setOf("PLANNED", "PARTIALLY_PAID", "OVERDUE") }
                        .sumOf { (it.amountMinor - it.paidMinor).coerceAtLeast(0L) }
                    Triple(total, paid, payable)
                }
                WorkspaceData(
                    profile = profileDao.profile(org, projectId),
                    owners = owners,
                    units = units,
                    expenseCount = expenses.size,
                    pendingExpenseCount = expenses.count { it.approvalState != "APPROVED" && it.approvalState != "REJECTED" },
                    expenseTotalsByCurrency = expenseTotals,
                    purchaseInvoiceCount = finalizedInvoices.size,
                    pendingPurchaseInvoiceCount = invoices.count { it.status in setOf("DRAFT", "SUBMITTED") },
                    purchaseTotalsByCurrency = purchaseTotals,
                    contractCount = contracts.size,
                    paymentCount = payments.size
                )
            }
        } catch (e: Exception) {
            loadError = e.message ?: "خواندن پرونده پروژه ناموفق بود."
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("پرونده پروژه", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(projectName.ifBlank { "پروژه نامشخص" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { reloadToken += 1 }) {
                        Text("تازه‌سازی")
                    }
                    OutlinedButton(onClick = { (context as? ComponentActivity)?.finish() }) {
                        Text("بازگشت")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("پرونده جامع پروژه", color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.titleMedium)
                            Text(projectName, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("تمام اطلاعات، عملیات و سوابق این پروژه از یک نقطه مدیریت می‌شود.", color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
                item {
                    SectionCard("دسترسی سریع به بخش‌های پروژه") {
                        Text("بخش موردنیاز را مستقیم باز کن؛ اطلاعات و سوابق پایین‌تر قرار دارند.", style = MaterialTheme.typography.bodySmall)
                        var financeOpen by remember { mutableStateOf(false) }
                        var peopleOpen by remember { mutableStateOf(false) }
                        var siteOpen by remember { mutableStateOf(false) }
                        WorkspaceButton("مالی و خرید", "Finance") {
                            context.startActivity(Intent(context, FinanceActivity::class.java).putExtra("project_name", projectName))
                        }
                        WorkspaceButton("ثبت و پیگیری خریدها", "Purchases") {
                            context.startActivity(Intent(context, ProjectPurchasesActivity::class.java).putExtra("project_name", projectName))
                        }
                        WorkspaceButton("فروش واحدها", "Sales") {
                            context.startActivity(Intent(context, ProjectSalesActivity::class.java).putExtra("project_name", projectName))
                        }
                        OutlinedButton(onClick = { peopleOpen = !peopleOpen }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (peopleOpen) "بستن امور قرارداد و کارکنان" else "قراردادها و کارکنان  ·  بیشتر")
                        }
                        if (peopleOpen) {
                            WorkspaceButton("قراردادها و استادکاران", "Contractors") {
                                context.startActivity(Intent(context, ContractorDirectoryActivity::class.java).putExtra("project_name", projectName))
                            }
                            WorkspaceButton("تیم و کارکنان", "Team") {
                                context.startActivity(Intent(context, ProjectTeamActivity::class.java).putExtra("project_name", projectName))
                            }
                        }
                        OutlinedButton(onClick = { siteOpen = !siteOpen }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (siteOpen) "بستن امور کارگاه و نقشه" else "کارگاه و نقشه  ·  بیشتر")
                        }
                        if (siteOpen) {
                            WorkspaceButton("عملیات و حضور و غیاب", "Operations") {
                                context.startActivity(Intent(context, OperationsActivity::class.java).putExtra("project_name", projectName))
                            }
                            WorkspaceButton("متره و برآورد", "Estimate") {
                                context.startActivity(Intent(context, BuildingEstimatorActivity::class.java).putExtra("project_name", projectName))
                            }
                            WorkspaceButton("نقشه و اندازه‌گیری", "Plans") {
                                context.startActivity(Intent(context, PlanMeasurementActivity::class.java).putExtra("project_name", projectName))
                            }
                        }
                        OutlinedButton(onClick = { financeOpen = !financeOpen }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (financeOpen) "بستن اسناد و دستیار" else "اسناد و دستیار هوشمند  ·  بیشتر")
                        }
                        if (financeOpen) {
                            WorkspaceButton("اسناد و مجوزها", "Documents") {
                                context.startActivity(Intent(context, DocumentsActivity::class.java).putExtra("project_name", projectName))
                            }
                            WorkspaceButton("دستیار هوشمند پروژه", "AI") {
                                context.startActivity(Intent(context, UnifiedAiStudioActivity::class.java).putExtra("project_name", projectName))
                            }
                        }
                    }
                }
                if (data == null && loadError.isBlank()) {
                    item { CircularProgressIndicator() }
                }
                if (loadError.isNotBlank()) {
                    item {
                        SectionCard("بارگذاری پرونده ناموفق بود") {
                            Text(loadError, color = MaterialTheme.colorScheme.error)
                            OutlinedButton(
                                onClick = { reloadToken += 1 },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("تلاش دوباره")
                            }
                        }
                    }
                }
                data?.let { d ->
                    item {
                        SectionCard("۱. مشخصات فنی و ملکی") {
                            val p = d.profile
                            if (p == null) {
                                Text("برای این پروژه هنوز پرونده فنی در پایگاه داده ثبت نشده است.")
                            } else {
                                InfoLine("نشانی", p.address)
                                InfoLine("نوع پروژه", projectTypeLabel(p.projectType))
                                InfoLine("شماره سند / پلاک", p.deedNumber)
                                InfoLine("شماره پروانه", p.permitNumber)
                                InfoLine("مساحت زمین", area(p.landAreaSqm))
                                InfoLine("زیربنای کل", area(p.grossFloorAreaSqm))
                                InfoLine("زیربنای مفید", area(p.netAreaSqm))
                                InfoLine("ساختمان", p.buildingCount.toString())
                                InfoLine("طبقات روی زمین", p.floorsAbove.toString())
                                InfoLine("زیرزمین", p.floorsBelow.toString())
                                InfoLine("واحد مسکونی", p.residentialUnitCount.toString())
                                InfoLine("واحد تجاری", p.commercialUnitCount.toString())
                                InfoLine("واحد اداری", p.officeUnitCount.toString())
                                InfoLine("پارکینگ", p.parkingCount.toString())
                                InfoLine("انباری", p.storageCount.toString())
                                if (p.notes.isNotBlank()) InfoLine("توضیحات", p.notes)
                            }
                        }
                    }
                    item {
                        SectionCard("۲. مالکین و سهم مشارکت") {
                            if (d.owners.isEmpty()) Text("مالک یا سهم مشارکت ثبت نشده است.")
                            d.owners.forEach { owner ->
                                InfoLine(owner.name, "${owner.shareBasisPoints / 100.0}%  |  آورده: ${money.format(owner.contributionAmountRial)} ریال")
                            }
                            InfoLine("جمع سهم ثبت‌شده", "${d.owners.sumOf { it.shareBasisPoints } / 100.0}%")
                        }
                    }
                    item {
                        SectionCard("۳. ساختمان‌ها و واحدها") {
                            InfoLine("تعداد واحدهای ثبت‌شده", d.units.size.toString())
                            if (d.units.isEmpty()) Text("واحدی برای این پروژه ثبت نشده است.")
                        }
                    }
                    items(d.units, key = { it.id }) { unit ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("واحد ${unit.unitNumber}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text("ساختمان ${unit.buildingNumber} | طبقه ${unit.floorNumber} | ${useTypeLabel(unit.useType)}")
                                InfoLine("متراژ", area(unit.areaSqm))
                                InfoLine("پارکینگ", unit.parkingNumber.orEmpty().ifBlank { "ثبت نشده" })
                                InfoLine("انباری", unit.storageNumber.orEmpty().ifBlank { "ثبت نشده" })
                                InfoLine("مالک", d.owners.firstOrNull { it.id == unit.ownerId }?.name ?: "تعیین نشده")
                                InfoLine("وضعیت فروش", unit.saleStatus)
                                if (unit.salePriceRial > 0L) InfoLine("قیمت فروش", "${money.format(unit.salePriceRial)} ریال")
                                if (unit.notes.isNotBlank()) InfoLine("توضیحات", unit.notes)
                            }
                        }
                    }
                    item {
                        SectionCard("۴. خلاصه دفتر مالی و خریدها") {
                            Text("دفتر هزینه‌ها و قراردادها", fontWeight = FontWeight.Bold)
                            InfoLine("تعداد کل رکوردهای هزینه", d.expenseCount.toString())
                            InfoLine("هزینه‌های منتظر تأیید یا تأییدنشده", d.pendingExpenseCount.toString())
                            if (d.expenseTotalsByCurrency.isEmpty()) Text("هزینه‌ای در دفتر مالی ثبت نشده است.")
                            d.expenseTotalsByCurrency.toSortedMap().forEach { (currency, totals) ->
                                InfoLine("جمع هزینه‌ها ($currency)", money.format(totals.first))
                                InfoLine("پرداخت ثبت‌شده ($currency)", money.format(totals.second))
                                InfoLine("مانده هزینه‌ها ($currency)", money.format(totals.third))
                            }
                            InfoLine("تعداد قراردادهای مالی", d.contractCount.toString())
                            InfoLine("تعداد تراکنش‌های پرداخت", d.paymentCount.toString())
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text("دفتر خریدها و فاکتورها", fontWeight = FontWeight.Bold)
                            InfoLine("تعداد فاکتورهای تأییدشده", d.purchaseInvoiceCount.toString())
                            InfoLine("پیش‌نویس / منتظر بررسی", d.pendingPurchaseInvoiceCount.toString())
                            if (d.purchaseTotalsByCurrency.isEmpty()) Text("فاکتور خریدی در دفتر خریدها ثبت نشده است.")
                            d.purchaseTotalsByCurrency.toSortedMap().forEach { (currency, totals) ->
                                InfoLine("جمع فاکتورها ($currency)", purchaseMoneyLabel(totals.first, currency))
                                InfoLine("پرداخت اقساط ($currency)", purchaseMoneyLabel(totals.second, currency))
                                InfoLine("مانده اقساط ($currency)", purchaseMoneyLabel(totals.third, currency))
                            }
                            Text("دفتر هزینه‌ها و دفتر فاکتورهای خرید دو مجموعه رکورد مستقل‌اند؛ ارقام آن‌ها برای جلوگیری از دوباره‌شماری با هم جمع نشده‌اند. سوابق محلی قدیمی نیز تا زمان مهاجرت یا همگام‌سازی در این گزارش نیستند.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value.ifBlank { "ثبت نشده" }, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun WorkspaceButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label)
    }
}

private fun purchaseMoneyLabel(value: Long, currency: String): String =
    if (currency == "USD") "$" + String.format(Locale.US, "%,.2f", value / 100.0)
    else NumberFormat.getNumberInstance(Locale.forLanguageTag("fa-IR")).format(value) + " " + currency

private fun area(value: Double): String =
    if (value > 0.0) "${NumberFormat.getNumberInstance(Locale.forLanguageTag("fa-IR")).format(value)} مترمربع" else "ثبت نشده"

private fun projectTypeLabel(value: String): String = when (value) {
    "RESIDENTIAL" -> "مسکونی"
    "COMMERCIAL" -> "تجاری"
    "OFFICE" -> "اداری"
    else -> "مختلط"
}

private fun useTypeLabel(value: String): String = when (value) {
    "RESIDENTIAL" -> "مسکونی"
    "COMMERCIAL" -> "تجاری"
    "OFFICE" -> "اداری"
    else -> value
}
