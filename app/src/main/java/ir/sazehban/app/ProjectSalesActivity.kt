package ir.sazehban.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import ir.sazehban.app.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

class ProjectSalesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectName = intent.getStringExtra("project_name").orEmpty().ifBlank { "پروژه نمونه" }
        setContent { SazehbanTheme { ProjectSalesScreen(this, projectName) } }
    }
}

private fun salesProjectId(name: String): String = MessageDigest.getInstance("SHA-256")
    .digest(name.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
    .take(16).joinToString("") { "%02x".format(it) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectSalesScreen(context: Context, projectName: String) {
    val org = "local-default-organization"
    val projectId = remember(projectName) { salesProjectId(projectName) }
    val db = remember { SazehbanDatabase.get(context) }
    val salesDao = remember { db.projectSales() }
    val chequeDao = remember { db.projectCheques() }
    val profiles = remember { db.projectProfiles() }
    val scope = rememberCoroutineScope()

    var units by remember { mutableStateOf<List<ProjectUnitEntity>>(emptyList()) }
    var sales by remember { mutableStateOf<List<UnitSaleEntity>>(emptyList()) }
    var selectedInstallments by remember { mutableStateOf<List<UnitSaleInstallmentEntity>>(emptyList()) }
    var selectedPayments by remember { mutableStateOf<List<UnitSalePaymentEntity>>(emptyList()) }
    var cheques by remember { mutableStateOf<List<ProjectChequeEntity>>(emptyList()) }
    var selectedUnitId by remember { mutableStateOf("") }
    var buyer by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var contractNo by remember { mutableStateOf("") }
    var total by remember { mutableStateOf("") }
    var downPayment by remember { mutableStateOf("0") }
    var downPaymentMethod by remember { mutableStateOf("CASH") }
    var downPaymentReference by remember { mutableStateOf("") }
    var downPaymentChequeBank by remember { mutableStateOf("") }
    var downPaymentChequeDueDate by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var contractDate by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var installmentPlan by remember { mutableStateOf("") }
    var selectedSaleId by remember { mutableStateOf("") }
    var buyerPaymentAmount by remember { mutableStateOf("") }
    var buyerPaymentDate by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var buyerPaymentMethod by remember { mutableStateOf("TRANSFER") }
    var buyerPaymentReference by remember { mutableStateOf("") }
    var buyerChequeBank by remember { mutableStateOf("") }
    var buyerChequeDueDate by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var saleType by remember { mutableStateOf("CASH") }
    var saleNotes by remember { mutableStateOf("") }

    var chequeDirection by remember { mutableStateOf("RECEIVED") }
    var chequeNumber by remember { mutableStateOf("") }
    var bank by remember { mutableStateOf("") }
    var drawer by remember { mutableStateOf("") }
    var chequeAmount by remember { mutableStateOf("") }
    var chequeDue by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var chequeNotes by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var directionFilter by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<ProjectSearchResult>>(emptyList()) }
    var searchBusy by remember { mutableStateOf(false) }

    suspend fun reload() {
        val loaded = withContext(Dispatchers.IO) {
            Triple(
                profiles.units(org, projectId),
                salesDao.sales(org, projectId),
                chequeDao.cheques(org, projectId, directionFilter)
            )
        }
        units = loaded.first
        sales = loaded.second
        cheques = loaded.third
        if (selectedUnitId.isBlank()) selectedUnitId = units.firstOrNull()?.id.orEmpty()
        if (selectedSaleId.isBlank() || sales.none { it.id == selectedSaleId }) {
            selectedSaleId = sales.firstOrNull { it.status != "PAID" }?.id ?: sales.firstOrNull()?.id.orEmpty()
        }
    }
    LaunchedEffect(projectId, directionFilter) { reload() }
    LaunchedEffect(projectId, selectedSaleId) {
        if (selectedSaleId.isBlank()) {
            selectedInstallments = emptyList()
            selectedPayments = emptyList()
        } else {
            val details = withContext(Dispatchers.IO) {
                salesDao.installments(org, projectId, selectedSaleId) to
                    salesDao.payments(org, projectId, selectedSaleId)
            }
            selectedInstallments = details.first
            selectedPayments = details.second
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("فروش واحدها و دفتر چک", style = MaterialTheme.typography.headlineSmall)
        Text("پروژه: $projectName", style = MaterialTheme.typography.bodyMedium)
        Text("جست‌وجوی سراسری پرونده پروژه", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = searchText, onValueChange = { searchText = it },
            label = { Text("نام، تلفن، شماره قرارداد، چک، فاکتور، فروشنده، واحد یا مبلغ") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        Button(
            enabled = !searchBusy && searchText.isNotBlank(),
            onClick = {
                scope.launch {
                    searchBusy = true
                    try {
                        val q = SazehbanFormat.normalizeDigits(searchText).trim().lowercase(Locale.ROOT)
                        searchResults = withContext(Dispatchers.IO) { db.globalSearch().searchProject(org, projectId, q, 200) }
                    } catch (e: Exception) { message = e.message ?: "جست‌وجو انجام نشد." }
                    finally { searchBusy = false }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (searchBusy) "در حال جست‌وجو..." else "جست‌وجو در همه بخش‌ها") }
        searchResults.forEach { result ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text("${result.kind} ـ ${result.title}", style = MaterialTheme.typography.titleSmall)
                    Text(result.subtitle, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("قرارداد فروش", style = MaterialTheme.typography.titleLarge)

        if (units.isEmpty()) {
            Text("ابتدا در پرونده پروژه، ساختمان و واحد را ثبت کنید.")
        } else {
            var unitMenu by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = unitMenu, onExpandedChange = { unitMenu = !unitMenu }) {
                OutlinedTextField(
                    value = units.firstOrNull { it.id == selectedUnitId }?.let { "ساختمان ${it.buildingNumber} ـ واحد ${it.unitNumber}" }.orEmpty(),
                    onValueChange = {}, readOnly = true, label = { Text("واحد مورد معامله") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(unitMenu) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = unitMenu, onDismissRequest = { unitMenu = false }) {
                    units.forEach { unit ->
                        DropdownMenuItem(
                            text = { Text("ساختمان ${unit.buildingNumber} ـ واحد ${unit.unitNumber}") },
                            onClick = { selectedUnitId = unit.id; unitMenu = false }
                        )
                    }
                }
            }
        }
        OutlinedTextField(buyer, { buyer = it }, label = { Text("نام خریدار") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(phone, { phone = it }, label = { Text("تلفن خریدار") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(contractNo, { contractNo = it }, label = { Text("شماره قرارداد") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(contractDate, { contractDate = it }, label = { Text("تاریخ قرارداد شمسی") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(total, { total = it }, label = { Text("مبلغ کل قرارداد (ریال)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(downPayment, { downPayment = it }, label = { Text("پیش‌پرداخت (ریال)") }, modifier = Modifier.fillMaxWidth())
        Text("روش پرداخت پیش‌پرداخت", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = downPaymentMethod == "CASH", onClick = { downPaymentMethod = "CASH" }, label = { Text("نقد") })
            FilterChip(selected = downPaymentMethod == "CARD", onClick = { downPaymentMethod = "CARD" }, label = { Text("کارت") })
            FilterChip(selected = downPaymentMethod == "TRANSFER", onClick = { downPaymentMethod = "TRANSFER" }, label = { Text("انتقال") })
            FilterChip(selected = downPaymentMethod == "CHEQUE", onClick = { downPaymentMethod = "CHEQUE" }, label = { Text("چک") })
        }
        OutlinedTextField(downPaymentReference, { downPaymentReference = it }, label = { Text("شماره پیگیری / شناسه چک پیش‌پرداخت") }, modifier = Modifier.fillMaxWidth())
        if (downPaymentMethod == "CHEQUE" && (SazehbanFormat.parseRial(downPayment) ?: 0L) > 0L) {
            OutlinedTextField(downPaymentChequeBank, { downPaymentChequeBank = it }, label = { Text("بانک چک پیش‌پرداخت") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(downPaymentChequeDueDate, { downPaymentChequeDueDate = it }, label = { Text("سررسید چک پیش‌پرداخت شمسی") }, modifier = Modifier.fillMaxWidth())
            Text("چک پیش‌پرداخت همراه قرارداد، در دفتر چک‌های دریافتی ثبت و به سند دریافت متصل می‌شود.", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(installmentPlan, { installmentPlan = it }, label = { Text("برنامه اقساط؛ هر خط: مبلغ ریال | تاریخ شمسی") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = saleType == "CASH", onClick = { saleType = "CASH" }, label = { Text("نقدی") })
            FilterChip(selected = saleType == "INSTALLMENT", onClick = { saleType = "INSTALLMENT" }, label = { Text("اقساطی") })
        }
        OutlinedTextField(saleNotes, { saleNotes = it }, label = { Text("شرایط و توضیحات قرارداد") }, modifier = Modifier.fillMaxWidth())
        Button(
            enabled = !saving && units.isNotEmpty(),
            onClick = {
                scope.launch {
                    saving = true
                    try {
                        val buyerName = buyer.trim()
                        val number = contractNo.trim()
                        val amount = SazehbanFormat.parseRial(total) ?: error("مبلغ کل قرارداد نامعتبر است.")
                        val down = SazehbanFormat.parseRial(downPayment) ?: error("پیش‌پرداخت نامعتبر است.")
                        require(buyerName.isNotBlank() && number.isNotBlank()) { "نام خریدار و شماره قرارداد الزامی است." }
                        require(amount > 0L && down in 0..amount) { "مبلغ قرارداد یا پیش‌پرداخت نامعتبر است." }
                        if (saleType == "CASH") require(down == amount) { "در فروش نقدی، مبلغ پیش‌پرداخت باید برابر کل قرارداد باشد." }
                        require(selectedUnitId.isNotBlank()) { "واحد مورد معامله را انتخاب کنید." }
                        val contractEpoch = SazehbanFormat.parseDateInputToEpochMillis(contractDate)
                            ?: error("تاریخ قرارداد شمسی معتبر نیست.")
                        val outstanding = amount - down
                        val now = System.currentTimeMillis()
                        val saleId = UUID.randomUUID().toString()
                        val downPaymentId = if (down > 0L) UUID.randomUUID().toString() else null
                        val downChequeDueEpoch = if (down > 0L && downPaymentMethod == "CHEQUE") {
                            require(downPaymentReference.isNotBlank()) { "شماره چک پیش‌پرداخت الزامی است." }
                            require(downPaymentChequeBank.isNotBlank()) { "بانک چک پیش‌پرداخت الزامی است." }
                            SazehbanFormat.parseDateInputToEpochMillis(downPaymentChequeDueDate)
                                ?: error("تاریخ سررسید چک پیش‌پرداخت معتبر نیست.")
                        } else null
                        val sale = UnitSaleEntity(
                            id = saleId, organizationId = org, projectId = projectId, unitId = selectedUnitId,
                            buyerName = buyerName, buyerNormalized = buyerName.lowercase(Locale.ROOT),
                            buyerPhone = phone.trim().ifBlank { null }, contractNumber = number,
                            contractDate = contractEpoch, saleType = saleType, currency = "IRR",
                            totalAmountMinor = amount, downPaymentMinor = down,
                            status = if (outstanding == 0L) "PAID" else "ACTIVE",
                            notes = saleNotes.trim(), createdAt = now, updatedAt = now
                        )
                        val installmentRows = if (outstanding == 0L) emptyList() else {
                            require(saleType == "INSTALLMENT") { "برای مانده قرارداد، نوع فروش اقساطی را انتخاب کنید." }
                            val parsed = installmentPlan.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.map { line ->
                                val parts = line.split("|", limit = 2)
                                require(parts.size == 2) { "هر قسط را در یک خط با قالب مبلغ | تاریخ شمسی وارد کنید." }
                                val installmentAmount = SazehbanFormat.parseRial(parts[0].trim())
                                    ?: error("مبلغ یکی از اقساط نامعتبر است.")
                                val installmentDate = SazehbanFormat.parseDateInputToEpochMillis(parts[1].trim())
                                    ?: error("تاریخ یکی از اقساط معتبر نیست.")
                                require(installmentAmount > 0L) { "مبلغ هر قسط باید مثبت باشد." }
                                installmentAmount to installmentDate
                            }.toList()
                            require(parsed.isNotEmpty()) { "برنامه اقساط را وارد کنید." }
                            require(parsed.sumOf { it.first } == outstanding) {
                                "جمع اقساط باید دقیقاً برابر مانده قرارداد پس از پیش‌پرداخت باشد."
                            }
                            parsed.map { (installmentAmount, installmentDate) ->
                                UnitSaleInstallmentEntity(
                                    id = UUID.randomUUID().toString(), organizationId = org, projectId = projectId,
                                    saleId = saleId, amountMinor = installmentAmount, currency = "IRR",
                                    dueDate = installmentDate, createdAt = now, updatedAt = now
                                )
                            }
                        }
                        db.withTransaction {
                            require(salesDao.duplicateContractCount(org, projectId, number) == 0) {
                                "شماره قرارداد قبلاً در این پروژه ثبت شده است."
                            }
                            require(salesDao.activeSaleForUnitCount(org, projectId, selectedUnitId) == 0) {
                                "برای این واحد قبلاً قرارداد فروش فعال ثبت شده است."
                            }
                            salesDao.insertSale(sale)
                            if (installmentRows.isNotEmpty()) salesDao.insertInstallments(installmentRows)
                            if (down > 0L) {
                                salesDao.insertPayment(UnitSalePaymentEntity(
                                    id = downPaymentId!!, organizationId = org, projectId = projectId,
                                    saleId = saleId, amountMinor = down, currency = "IRR", paidAt = now,
                                    paymentMethod = downPaymentMethod, referenceNumber = downPaymentReference.trim().ifBlank { null }, note = "پیش‌پرداخت قرارداد",
                                    createdBy = "local-user", createdAt = now
                                ))
                                if (downPaymentMethod == "CHEQUE") {
                                    val chequeNumber = downPaymentReference.trim()
                                    require(chequeDao.duplicateChequeCount(org, projectId, "RECEIVED", chequeNumber) == 0) {
                                        "این شماره چک قبلاً در دفتر چک‌های دریافتی پروژه ثبت شده است."
                                    }
                                    chequeDao.insert(ProjectChequeEntity(
                                        id = UUID.randomUUID().toString(), organizationId = org, projectId = projectId,
                                        direction = "RECEIVED", chequeNumber = chequeNumber, bankName = downPaymentChequeBank.trim(),
                                        branchName = null, drawerOrPayee = buyerName, amountMinor = down,
                                        currency = "IRR", issueDate = null, dueDate = downChequeDueEpoch!!,
                                        status = "PENDING", relatedEntityType = "SALE_PAYMENT", relatedEntityId = downPaymentId,
                                        notes = "چک پیش‌پرداخت قرارداد $number", createdAt = now, updatedAt = now
                                    ))
                                }
                            }
                        }
                        buyer = ""; phone = ""; contractNo = ""; total = ""; downPayment = "0"; downPaymentMethod = "CASH"; downPaymentReference = ""; downPaymentChequeBank = ""; saleNotes = ""
                        message = "قرارداد فروش ثبت شد."
                        reload()
                    } catch (e: Exception) { message = e.message ?: "ثبت قرارداد ناموفق بود." }
                    finally { saving = false }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (saving) "در حال ثبت..." else "ثبت قرارداد فروش") }

        HorizontalDivider()
        Text("دفتر چک‌های پروژه", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = chequeDirection == "RECEIVED", onClick = { chequeDirection = "RECEIVED"; directionFilter = "RECEIVED" }, label = { Text("چک دریافتی") })
            FilterChip(selected = chequeDirection == "ISSUED", onClick = { chequeDirection = "ISSUED"; directionFilter = "ISSUED" }, label = { Text("چک پرداختی") })
        }
        OutlinedTextField(chequeNumber, { chequeNumber = it }, label = { Text("شماره چک") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(bank, { bank = it }, label = { Text("بانک و شعبه") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(drawer, { drawer = it }, label = { Text(if (chequeDirection == "RECEIVED") "صادرکننده چک" else "ذی‌نفع / دریافت‌کننده") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(chequeAmount, { chequeAmount = it }, label = { Text("مبلغ چک (ریال)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(chequeDue, { chequeDue = it }, label = { Text("تاریخ سررسید شمسی") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(chequeNotes, { chequeNotes = it }, label = { Text("توضیحات") }, modifier = Modifier.fillMaxWidth())
        Button(
            enabled = !saving,
            onClick = {
                scope.launch {
                    saving = true
                    try {
                        val number = chequeNumber.trim()
                        val amount = SazehbanFormat.parseRial(chequeAmount) ?: error("مبلغ چک نامعتبر است.")
                        val due = SazehbanFormat.parseDateInputToEpochMillis(chequeDue) ?: error("تاریخ سررسید چک معتبر نیست.")
                        require(number.isNotBlank() && bank.isNotBlank() && drawer.isNotBlank() && amount > 0L) {
                            "شماره چک، بانک، نام صادرکننده/ذی‌نفع و مبلغ الزامی است."
                        }
                        val now = System.currentTimeMillis()
                        db.withTransaction {
                            require(chequeDao.duplicateChequeCount(org, projectId, chequeDirection, number) == 0) {
                                "این شماره چک در دفتر همین پروژه و همین نوع قبلاً ثبت شده است."
                            }
                            chequeDao.insert(ProjectChequeEntity(
                                id = UUID.randomUUID().toString(), organizationId = org, projectId = projectId,
                                direction = chequeDirection, chequeNumber = number, bankName = bank.trim(),
                                branchName = null, drawerOrPayee = drawer.trim(), amountMinor = amount,
                                currency = "IRR", issueDate = null, dueDate = due, status = "PENDING",
                                relatedEntityType = null, relatedEntityId = null, notes = chequeNotes.trim(),
                                createdAt = now, updatedAt = now
                            ))
                        }
                        chequeNumber = ""; bank = ""; drawer = ""; chequeAmount = ""; chequeNotes = ""
                        message = "چک در دفتر پروژه ثبت شد."
                        reload()
                    } catch (e: Exception) { message = e.message ?: "ثبت چک ناموفق بود." }
                    finally { saving = false }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("ثبت چک") }

        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        HorizontalDivider()
        HorizontalDivider()
        Text("ثبت دریافت از خریدار", style = MaterialTheme.typography.titleLarge)
        if (sales.isEmpty()) {
            Text("ابتدا قرارداد فروش ثبت کنید.")
        } else {
            var saleMenu by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = saleMenu, onExpandedChange = { saleMenu = !saleMenu }) {
                OutlinedTextField(
                    value = sales.firstOrNull { it.id == selectedSaleId }?.let { "${it.contractNumber} ـ ${it.buyerName}" }.orEmpty(),
                    onValueChange = {}, readOnly = true, label = { Text("قرارداد خریدار") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(saleMenu) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = saleMenu, onDismissRequest = { saleMenu = false }) {
                    sales.filter { it.status != "PAID" }.forEach { sale ->
                        DropdownMenuItem(
                            text = { Text("${sale.contractNumber} ـ ${sale.buyerName}") },
                            onClick = { selectedSaleId = sale.id; saleMenu = false }
                        )
                    }
                }
            }
            OutlinedTextField(buyerPaymentAmount, { buyerPaymentAmount = it }, label = { Text("مبلغ دریافتی (ریال)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(buyerPaymentDate, { buyerPaymentDate = it }, label = { Text("تاریخ دریافت شمسی") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = buyerPaymentMethod == "CASH", onClick = { buyerPaymentMethod = "CASH" }, label = { Text("نقد") })
                FilterChip(selected = buyerPaymentMethod == "CARD", onClick = { buyerPaymentMethod = "CARD" }, label = { Text("کارت") })
                FilterChip(selected = buyerPaymentMethod == "TRANSFER", onClick = { buyerPaymentMethod = "TRANSFER" }, label = { Text("انتقال") })
                FilterChip(selected = buyerPaymentMethod == "CHEQUE", onClick = { buyerPaymentMethod = "CHEQUE" }, label = { Text("چک") })
            }
            OutlinedTextField(buyerPaymentReference, { buyerPaymentReference = it }, label = { Text("شماره پیگیری / شماره چک") }, modifier = Modifier.fillMaxWidth())
            if (buyerPaymentMethod == "CHEQUE") {
                OutlinedTextField(buyerChequeBank, { buyerChequeBank = it }, label = { Text("بانک چک دریافتی") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(buyerChequeDueDate, { buyerChequeDueDate = it }, label = { Text("سررسید چک شمسی") }, modifier = Modifier.fillMaxWidth())
                Text("با ثبت دریافت، چک در دفتر چک‌های دریافتی ثبت و به همین پرداخت پیوند داده می‌شود.", style = MaterialTheme.typography.bodySmall)
            }
            Button(
                enabled = !saving && selectedSaleId.isNotBlank(),
                onClick = {
                    scope.launch {
                        saving = true
                        try {
                            val amount = SazehbanFormat.parseRial(buyerPaymentAmount) ?: error("مبلغ دریافت نامعتبر است.")
                            require(amount > 0L) { "مبلغ دریافت باید مثبت باشد." }
                            val paidAt = SazehbanFormat.parseDateInputToEpochMillis(buyerPaymentDate)
                                ?: error("تاریخ دریافت معتبر نیست.")
                            val selectedSale = sales.firstOrNull { it.id == selectedSaleId } ?: error("قرارداد انتخاب‌شده پیدا نشد.")
                            val now = System.currentTimeMillis()
                            val paymentId = UUID.randomUUID().toString()
                            val reference = buyerPaymentReference.trim().ifBlank { null }
                            val chequeDueEpoch = if (buyerPaymentMethod == "CHEQUE") {
                                require(!reference.isNullOrBlank()) { "شماره چک الزامی است." }
                                require(buyerChequeBank.isNotBlank()) { "نام بانک چک الزامی است." }
                                SazehbanFormat.parseDateInputToEpochMillis(buyerChequeDueDate)
                                    ?: error("تاریخ سررسید چک معتبر نیست.")
                            } else null
                            withContext(Dispatchers.IO) {
                                db.withTransaction {
                                    salesDao.recordSalePayment(
                                        org, projectId, selectedSaleId,
                                        UnitSalePaymentEntity(
                                            id = paymentId, organizationId = org, projectId = projectId,
                                            saleId = selectedSaleId, amountMinor = amount, currency = selectedSale.currency,
                                            paidAt = paidAt, paymentMethod = buyerPaymentMethod,
                                            referenceNumber = reference,
                                            note = "دریافت ثبت‌شده از خریدار", createdBy = "local-user", createdAt = now
                                        ), now
                                    )
                                    if (buyerPaymentMethod == "CHEQUE") {
                                        require(chequeDao.duplicateChequeCount(org, projectId, "RECEIVED", reference!!) == 0) {
                                            "این شماره چک قبلاً در دفتر چک‌های دریافتی پروژه ثبت شده است."
                                        }
                                        chequeDao.insert(ProjectChequeEntity(
                                            id = UUID.randomUUID().toString(), organizationId = org, projectId = projectId,
                                            direction = "RECEIVED", chequeNumber = reference!!, bankName = buyerChequeBank.trim(),
                                            branchName = null, drawerOrPayee = selectedSale.buyerName, amountMinor = amount,
                                            currency = selectedSale.currency, issueDate = null, dueDate = chequeDueEpoch!!,
                                            status = "PENDING", relatedEntityType = "SALE_PAYMENT", relatedEntityId = paymentId,
                                            notes = "چک مرتبط با دریافت قرارداد ${selectedSale.contractNumber}", createdAt = now, updatedAt = now
                                        ))
                                    }
                                }
                            }
                            buyerPaymentAmount = ""; buyerPaymentReference = ""; buyerChequeBank = ""
                            message = "دریافت خریدار ثبت و به ترتیب سررسید بین اقساط تخصیص یافت."
                            reload()
                            val refreshedDetails = withContext(Dispatchers.IO) {
                                salesDao.installments(org, projectId, selectedSaleId) to
                                    salesDao.payments(org, projectId, selectedSaleId)
                            }
                            selectedInstallments = refreshedDetails.first
                            selectedPayments = refreshedDetails.second
                        } catch (e: Exception) { message = e.message ?: "ثبت دریافت ناموفق بود." }
                        finally { saving = false }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("ثبت دریافت و تخصیص خودکار به اقساط") }
        }
        Text("اقساط و گردش دریافت قرارداد انتخاب‌شده", style = MaterialTheme.typography.titleLarge)
        if (selectedSaleId.isNotBlank()) {
            val selectedContract = sales.firstOrNull { it.id == selectedSaleId }
            if (selectedContract != null) {
                Text("قرارداد ${selectedContract.contractNumber} ـ ${selectedContract.buyerName}")
                Text("پیش‌پرداخت: ${SazehbanFormat.formatRial(selectedContract.downPaymentMinor)} | کل قرارداد: ${SazehbanFormat.formatRial(selectedContract.totalAmountMinor)}")
            }
        }
        if (selectedInstallments.isEmpty()) Text("برای این قرارداد قسط بازی ثبت نشده است.")
        selectedInstallments.forEachIndexed { index, installment ->
            val due = installment.dueDate?.let { SazehbanFormat.formatEpochMillisJalali(it) } ?: "بدون سررسید"
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("قسط ${index + 1} ـ $due", style = MaterialTheme.typography.titleSmall)
                    Text("مبلغ: ${SazehbanFormat.formatRial(installment.amountMinor)} | پرداخت‌شده: ${SazehbanFormat.formatRial(installment.paidMinor)}")
                    Text("مانده: ${SazehbanFormat.formatRial((installment.amountMinor - installment.paidMinor).coerceAtLeast(0L))} | وضعیت: ${installment.status}")
                }
            }
        }
        Text("سوابق دریافت خریدار: ${selectedPayments.size}", style = MaterialTheme.typography.titleMedium)
        selectedPayments.forEach { payment ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${SazehbanFormat.formatRial(payment.amountMinor)} ـ ${payment.paymentMethod}", style = MaterialTheme.typography.titleSmall)
                    Text("تاریخ: ${SazehbanFormat.formatEpochMillisJalali(payment.paidAt)} | پیگیری: ${payment.referenceNumber ?: "ندارد"}")
                    if (payment.note.isNotBlank()) Text(payment.note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("قراردادهای ثبت‌شده: ${sales.size}", style = MaterialTheme.typography.titleMedium)
        sales.forEach { sale ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${sale.contractNumber} ـ ${sale.buyerName}", style = MaterialTheme.typography.titleSmall)
                    Text("مبلغ: ${SazehbanFormat.formatRial(sale.totalAmountMinor)} | وضعیت: ${sale.status}")
                    Text("تلفن: ${sale.buyerPhone ?: "ثبت نشده"}")
                }
            }
        }
        Text("چک‌های ثبت‌شده: ${cheques.size}", style = MaterialTheme.typography.titleMedium)
        cheques.forEach { cheque ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${if (cheque.direction == "RECEIVED") "دریافتی" else "پرداختی"} ـ ${cheque.chequeNumber}", style = MaterialTheme.typography.titleSmall)
                    Text("${cheque.drawerOrPayee} | ${cheque.bankName}")
                    Text("مبلغ: ${SazehbanFormat.formatRial(cheque.amountMinor)} | وضعیت: ${cheque.status}")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val next = when {
                            cheque.direction == "RECEIVED" && cheque.status == "PENDING" -> "DEPOSITED"
                            cheque.direction == "RECEIVED" && cheque.status == "DEPOSITED" -> "CLEARED"
                            cheque.direction == "ISSUED" && cheque.status == "PENDING" -> "DELIVERED"
                            cheque.direction == "ISSUED" && cheque.status == "DELIVERED" -> "CLEARED"
                            else -> null
                        }
                        if (next != null) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { chequeDao.transition(org, projectId, cheque.id, next, System.currentTimeMillis()) }; reload() }
                                        .onFailure { message = it.message ?: "تغییر وضعیت ناموفق بود." }
                                }
                            }) { Text(when(next) { "DEPOSITED" -> "ثبت در بانک"; "DELIVERED" -> "تحویل شد"; else -> "تسویه شد" }) }
                        }
                        val canReturn = (cheque.direction == "RECEIVED" && cheque.status in setOf("PENDING", "DEPOSITED")) ||
                            (cheque.direction == "ISSUED" && cheque.status == "DELIVERED")
                        if (canReturn) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            chequeDao.transition(org, projectId, cheque.id, "RETURNED", System.currentTimeMillis())
                                        }
                                        reload()
                                    }.onFailure { message = it.message ?: "ثبت برگشت چک ناموفق بود." }
                                }
                            }) { Text("برگشت خورد") }
                        }
                        if (cheque.status == "PENDING") {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            chequeDao.transition(org, projectId, cheque.id, "CANCELLED", System.currentTimeMillis())
                                        }
                                        reload()
                                    }.onFailure { message = it.message ?: "لغو چک ناموفق بود." }
                                }
                            }) { Text("لغو") }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}
