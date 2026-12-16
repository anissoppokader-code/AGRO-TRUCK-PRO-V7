package com.agrotruck.weighbridge

import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.text.Normalizer
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val Forest = Color(0xFF145C43)
private val Pale = Color(0xFFEAF5EF)
private val Orange = Color(0xFFE88925)
private val Ink = Color(0xFF172A25)

private data class OcrLineInfo(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

private data class WeighRecord(
    val id: String,
    val date: String,
    val truck: String,
    val serial: String,
    val driver: String,
    val cargo: String,
    val emptyQ: Double,
    val loadedQ: Double,
    val netQ: Double,
    val receipt: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Forest, secondary = Orange, background = Pale)) {
                WeighbridgeScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WeighbridgeScreen() {
    val context = LocalContext.current
    var truck by remember { mutableStateOf("") }
    var serial by remember { mutableStateOf("") }
    var driver by remember { mutableStateOf("") }
    var cargo by remember { mutableStateOf("") }
    var emptyText by remember { mutableStateOf("") }
    var loadedText by remember { mutableStateOf("") }
    var receiptText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("جاهز لإدخال بيانات البون") }
    var records by remember { mutableStateOf(loadRecords(context)) }
    var showHistory by remember { mutableStateOf(false) }
    var speechTarget by remember { mutableStateOf("loaded") }
    var photoTarget by remember { mutableStateOf("receipt") }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingPhotoTarget by remember { mutableStateOf("receipt") }
    var exportKind by remember { mutableStateOf("csv") }

    val emptyQ = emptyText.toDecimalQ()
    val loadedQ = loadedText.toDecimalQ()
    val netQ = loadedQ - emptyQ

    fun setField(target: String, value: String) {
        when (target) {
            "truck" -> truck = value
            "serial" -> serial = value
            "driver" -> driver = value
            "cargo" -> cargo = value
            "empty" -> emptyText = value
            "loaded" -> loadedText = value
        }
    }

    fun extractWeightValue(text: String, labels: List<String>): String? =
        extractLabeledNumber(text, labels, allowLongIdentifier = false)

    fun extractSerialValue(text: String, labels: List<String>): String? =
        extractLabeledNumber(text, labels, allowLongIdentifier = true)

    fun applyOcr(text: String, target: String, ocrLines: List<OcrLineInfo> = emptyList()) {
        receiptText = text
        var found = 0
        if (target == "receipt" || target == "all") {
            val emptyCandidate = extractReceiptNumber(text, ocrLines, listOf("Poids vide", "Poids à vide", "Tare", "الوزن الفارغ", "فارغة"), allowLongIdentifier = false)
            val loadedCandidate = extractReceiptNumber(text, ocrLines, listOf("Poids plein", "Poids chargé", "Poids total", "Gross weight", "الوزن المحمل", "محملة"), allowLongIdentifier = false)
            if (emptyCandidate != null) { emptyText = emptyCandidate; found++ }
            if (loadedCandidate != null && loadedCandidate != emptyCandidate) { loadedText = loadedCandidate; found++ }
            extractReceiptNumber(text, ocrLines, listOf("N° Série", "No Série", "N Serie", "Numero", "N° ticket", "Ticket", "رقم الوصل"), allowLongIdentifier = true)?.let { serial = it; found++ }
            extractTextValue(text, listOf("Chauffeur", "Conducteur", "Driver", "السائق"))?.let { driver = it; found++ }
            extractTextValue(text, listOf("Nom du Véhicule", "Nom du Vehicule", "Véhicule", "Vehicule", "Camion", "Matricule", "Immatriculation", "Truck", "الشاحنة"))?.let { truck = it; found++ }
            extractTextValue(text, listOf("Produit", "Marchandise", "Nature", "الحمولة"))?.let { cargo = it; found++ }
        } else {
            when (target) {
                "empty" -> {
                    val v = extractReceiptNumber(text, ocrLines, listOf("Poids vide", "Poids à vide", "Tare", "الوزن الفارغ", "فارغة"), allowLongIdentifier = false)
                    v?.let { emptyText = it.replace(',', '.'); found++ }
                }
                "loaded" -> {
                    val v = extractReceiptNumber(text, ocrLines, listOf("Poids plein", "Poids chargé", "Poids total", "Gross weight", "الوزن المحمل", "محملة"), allowLongIdentifier = false)
                    v?.let { loadedText = it.replace(',', '.'); found++ }
                }
                "serial" -> extractReceiptNumber(text, ocrLines, listOf("N° Série", "No Série", "N Serie", "Numero", "Ticket", "رقم الوصل"), allowLongIdentifier = true)?.let { serial = it; found++ }
                "truck" -> extractTextValue(text, listOf("Nom du Véhicule", "Nom du Vehicule", "Véhicule", "Vehicule", "Camion", "Matricule", "Immatriculation", "Truck"))?.let { truck = it; found++ }
                "driver" -> extractTextValue(text, listOf("Chauffeur", "Conducteur", "Driver"))?.let { driver = it; found++ }
                "cargo" -> extractTextValue(text, listOf("Produit", "Marchandise", "Nature"))?.let { cargo = it; found++ }
            }
        }
        status = if (found > 0) {
            "تم استخراج $found قيمة/بيان مبدئياً. راجع الأرقام والحقول قبل اعتماد الوزن؛ القيم الكبيرة التي تبدو بالكيلوغرام تُحوّل إلى قنطار."
        } else {
            "لم أجد قيمة مؤكدة للحقل المطلوب. لم أضع أي وزن افتراضي؛ أدخله يدوياً أو أعد تصوير البون."
        }
    }

    fun clearOcrTarget(target: String) {
        when (target) {
            "all", "receipt" -> {
                truck = ""; serial = ""; driver = ""; cargo = ""
                emptyText = ""; loadedText = ""
            }
            "empty" -> emptyText = ""
            "loaded" -> loadedText = ""
            "serial" -> serial = ""
            "truck" -> truck = ""
            "driver" -> driver = ""
            "cargo" -> cargo = ""
        }
    }

    fun processImage(uri: Uri, target: String) {
        clearOcrTarget(target)
        receiptText = ""
        status = "جارٍ تحليل صورة البون… لن يتم اعتماد أي رقم غير مرتبط بتسمية واضحة."
        try {
            val image = InputImage.fromFilePath(context, uri)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
                 .addOnSuccessListener { result ->
                    val lines = result.textBlocks.flatMap { block -> block.lines }.mapNotNull { line ->
                        val r = line.boundingBox ?: return@mapNotNull null
                        OcrLineInfo(line.text, r.left, r.top, r.right, r.bottom)
                    }
                    applyOcr(result.text, target, lines)
                }
                .addOnFailureListener { status = "تعذرت قراءة الصورة. جرّب صورة أوضح أو أدخل البيانات يدوياً." }
        } catch (_: Exception) {
            status = "تعذر فتح الصورة المحددة."
        }
    }

    val pickReceipt = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) processImage(uri, photoTarget)
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingPhotoUri
        if (success && uri != null) processImage(uri, pendingPhotoTarget)
        else status = "لم تكتمل عملية تصوير البون. حاول مجدداً."
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            val target = speechTarget
            if (target in setOf("empty", "loaded")) {
                val number = parseSpokenWeight(spoken)
                if (number != null) setField(target, number)
                else status = "لم أتعرف على الرقم بدقة. راجع الحقل أو أدخله يدوياً."
            } else setField(target, spoken.trim())
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) {
            try {
                when (exportKind) {
                    "csv" -> context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(recordsToCsv(records)) }
                    "json" -> context.contentResolver.openOutputStream(uri)?.use { it.write(recordsToJson(records).toByteArray(Charsets.UTF_8)) }
                    else -> context.contentResolver.openOutputStream(uri)?.use { writePdf(it, records) }
                }
                status = "تم تصدير ${records.size} سجل بنجاح."
            } catch (_: Exception) {
                status = "تعذر تصدير الملف. تحقق من مساحة التخزين."
            }
        }
    }

    fun startSpeech(target: String) {
        speechTarget = target
        val prompt = when (target) {
            "empty" -> "قل وزن الشاحنة فارغة بالقنطار"
            "loaded" -> "قل وزن الشاحنة محملة بالقنطار"
            else -> "قل البيانات المطلوبة بوضوح"
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-DZ")
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        try { speech.launch(intent) } catch (_: Exception) { status = "الإدخال الصوتي غير متاح على هذا الهاتف." }
    }

    fun scanField(target: String) {
        photoTarget = target
        pendingPhotoTarget = target
        try {
            val imageFile = File(context.cacheDir, "weighbridge_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", imageFile)
            pendingPhotoUri = uri
            takePhoto.launch(uri)
        } catch (_: Exception) {
            status = "تعذر تشغيل الكاميرا. استخدم الاستيراد من المعرض."
        }
    }

    Scaffold(
        containerColor = Pale,
        topBar = {
            TopAppBar(
                title = { Column {
                    Text("AGRO TRUCK PRO", fontWeight = FontWeight.Black, color = Color.White, fontSize = 20.sp)
                    Text("نظام الموازين الذكي للشاحنات", color = Color.White.copy(alpha = .9f), fontSize = 12.sp)
                } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest),
                actions = { IconButton(onClick = { showHistory = !showHistory }) {
                    Icon(Icons.Default.History, contentDescription = "الأرشيف", tint = Color.White)
                } }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            item {
                Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Forest)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        TruckScaleIllustration(Modifier.fillMaxWidth().height(112.dp))
                        Text("ميزان الشاحنات والحمولات", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                        Text("القنطار وحدة أساسية • 1 قنطار = 100 كغ", color = Color.White.copy(alpha = .85f), fontSize = 12.sp)
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Ink), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("الوزن الصافي الحالي", color = Color.White.copy(alpha = .8f))
                        Text(if (emptyText.isNotBlank() && loadedText.isNotBlank() && netQ >= 0) "${netQ.fmt()} قنطار" else "بانتظار الوزنين",
                            color = Color(0xFF8CF0B7), fontSize = 28.sp, fontWeight = FontWeight.Black)
                        Text(if (emptyText.isNotBlank() && loadedText.isNotBlank() && netQ >= 0) "${(netQ * 100).fmt()} كغ" else "لا توجد نتيجة معتمدة",
                            color = Color.White, fontSize = 17.sp)
                    }
                }
            }
            item { SectionTitle("بيانات الشاحنة") }
            item { SmartField("رقم الشاحنة", truck, { truck = it }, { startSpeech("truck") }, { scanField("truck") }) }
            item { SmartField("الرقم التسلسلي / رقم البون", serial, { serial = it }, { startSpeech("serial") }, { scanField("serial") }) }
            item { SmartField("اسم السائق", driver, { driver = it }, { startSpeech("driver") }, { scanField("driver") }) }
            item { SmartField("نوع الحمولة", cargo, { cargo = it }, { startSpeech("cargo") }, { scanField("cargo") }) }

            item { SectionTitle("قراءة البون تلقائياً") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("تصوير البون", Icons.Default.CameraAlt, Modifier.weight(1f)) { scanField("all") }
                    ActionButton("استيراد من المعرض", Icons.Default.Image, Modifier.weight(1f)) { photoTarget = "all"; pickReceipt.launch("image/*") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("إدخال صوتي", Icons.Default.Mic, Modifier.weight(1f), Orange) { startSpeech("loaded") }
                    ActionButton("مسح الخانات", Icons.Default.Refresh, Modifier.weight(1f), Color(0xFF52665E)) {
                        emptyText = ""; loadedText = ""; receiptText = ""; status = "تم مسح بيانات الوزن. لم يتم حذف الأرشيف."
                    }
                }
            }
            item { Text(status, color = Forest, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }

            item { SectionTitle("الأوزان — القنطار") }
            item { SmartWeightInput("وزن الشاحنة فارغة", emptyText, { emptyText = it }, { startSpeech("empty") }, { scanField("empty") }) }
            item { SmartWeightInput("وزن الشاحنة محملة", loadedText, { loadedText = it }, { startSpeech("loaded") }, { scanField("loaded") }) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("النتيجة المحسوبة آلياً", color = Forest, fontWeight = FontWeight.Bold)
                        SummaryRow("الوزن الفارغ", emptyQ)
                        SummaryRow("الوزن المحمل", loadedQ)
                        Divider(Modifier.padding(vertical = 6.dp))
                        SummaryRow("الوزن الصافي", if (netQ >= 0) netQ else 0.0, true)
                        if (emptyText.isNotBlank() && loadedText.isNotBlank() && netQ < 0) {
                            Text("تحذير: الوزن المحمل أقل من الوزن الفارغ. راجع البون.", color = Color.Red, fontWeight = FontWeight.Bold)
                        } else {
                            Text("بالدارجة: ${numberInDzWords(max(0.0, netQ))} قنطار", color = Forest, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
            item { SectionTitle("جدول تحويل الموازين") }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(12.dp)) {
                        TableHeader()
                        ConversionRow("فارغة", emptyQ)
                        ConversionRow("محملة", loadedQ)
                        ConversionRow("صافي الحمولة", max(0.0, netQ))
                    }
                }
            }
            item {
                Button(
                    onClick = {
                        if (truck.isBlank() || emptyText.isBlank() || loadedText.isBlank() || emptyQ <= 0.0 || loadedQ <= 0.0 || netQ <= 0.0) {
                            status = "أكمل رقم الشاحنة وأدخل وزنين صحيحين أكبر من الصفر، ويجب أن يكون المحمل أكبر من الفارغ."
                        } else {
                            val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                            val rec = WeighRecord(
                                id = "WB-${System.currentTimeMillis()}",
                                date = date, truck = truck.trim(), serial = serial.trim(),
                                driver = driver.trim(), cargo = cargo.trim(),
                                emptyQ = emptyQ, loadedQ = loadedQ, netQ = netQ, receipt = receiptText
                            )
                            records = listOf(rec) + records
                            saveRecords(context, records)
                            status = "تم حفظ سجل الوزن كاملاً على هذا الهاتف."
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("اعتماد الوزن وحفظه")
                }
            }
            item { SectionTitle("تصدير البيانات") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    ActionButton("CSV", Icons.Default.TableChart, Modifier.weight(1f)) { exportKind = "csv"; export.launch("agro-weighbridge-records.csv") }
                    ActionButton("JSON", Icons.Default.DataObject, Modifier.weight(1f)) { exportKind = "json"; export.launch("agro-weighbridge-records.json") }
                    ActionButton("PDF", Icons.Default.PictureAsPdf, Modifier.weight(1f)) { exportKind = "pdf"; export.launch("agro-weighbridge-records.pdf") }
                }
            }
            if (showHistory) {
                item { SectionTitle("أرشيف الموازين المحفوظة (${records.size})") }
                if (records.isEmpty()) item { Text("لا توجد سجلات محفوظة بعد.", color = Color.Gray) }
                items(records, key = { it.id }) { record ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text("الشاحنة ${record.truck} • ${record.date}", fontWeight = FontWeight.Bold, color = Forest)
                            Text("السائق: ${record.driver.ifBlank { "غير محدد" }} • الحمولة: ${record.cargo.ifBlank { "غير محددة" }}", fontSize = 12.sp)
                            Text("البون: ${record.serial.ifBlank { "غير محدد" }}", fontSize = 12.sp)
                            Text("فارغة ${record.emptyQ.fmt()} ق • محملة ${record.loadedQ.fmt()} ق • صافي ${record.netQ.fmt()} ق",
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (receiptText.isNotBlank()) item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8E9))) {
                    Column(Modifier.padding(12.dp)) {
                        Text("النص المستخرج من البون — للمراجعة", fontWeight = FontWeight.Bold, color = Forest)
                        Text(receiptText.take(4000), fontSize = 11.sp)
                    }
                }
            }
            item {
                Text(
                    "مهم: لا يعتمد التطبيق وزناً افتراضياً. إذا لم يتعرف على الرقم أو وحدته فستبقى الخانة دون تغيير حتى تراجعها يدوياً. نتائج OCR اقتراح أولي وليست بديلاً عن البون الأصلي.",
                    color = Color(0xFF80521B), fontSize = 11.sp, modifier = Modifier.padding(bottom = 12.dp)
                )
            }
        }
    }
}

@Composable private fun TruckScaleIllustration(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val baseY = h * .76f
        // Weighbridge platform and its supports
        drawRoundRect(Color(0xFFB8D5C7), topLeft = androidx.compose.ui.geometry.Offset(w*.08f, baseY),
            size = androidx.compose.ui.geometry.Size(w*.84f, h*.10f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f))
        drawRect(Color(0xFF91B6A5), androidx.compose.ui.geometry.Offset(w*.16f, baseY+h*.10f), androidx.compose.ui.geometry.Size(w*.06f,h*.12f))
        drawRect(Color(0xFF91B6A5), androidx.compose.ui.geometry.Offset(w*.78f, baseY+h*.10f), androidx.compose.ui.geometry.Size(w*.06f,h*.12f))
        // 3D-style truck trailer and cabin
        drawRoundRect(Color(0xFFE5A23C), androidx.compose.ui.geometry.Offset(w*.25f,h*.26f),
            androidx.compose.ui.geometry.Size(w*.43f,h*.43f), androidx.compose.ui.geometry.CornerRadius(9f))
        drawRect(Color(0xFFB97927), androidx.compose.ui.geometry.Offset(w*.25f,h*.26f), androidx.compose.ui.geometry.Size(w*.43f,h*.07f))
        drawRoundRect(Color(0xFFECEFEA), androidx.compose.ui.geometry.Offset(w*.68f,h*.43f),
            androidx.compose.ui.geometry.Size(w*.17f,h*.26f), androidx.compose.ui.geometry.CornerRadius(8f))
        drawRoundRect(Color(0xFF6FA5B8), androidx.compose.ui.geometry.Offset(w*.71f,h*.46f),
            androidx.compose.ui.geometry.Size(w*.10f,h*.09f), androidx.compose.ui.geometry.CornerRadius(4f))
        for (x in listOf(.34f,.58f,.74f)) {
            drawCircle(Color(0xFF1D2B27), h*.075f, androidx.compose.ui.geometry.Offset(w*x,baseY+h*.01f))
            drawCircle(Color(0xFFBFCAC4), h*.033f, androidx.compose.ui.geometry.Offset(w*x,baseY+h*.01f))
        }
        // Weigh scale dial and beam
        drawLine(Color.White, androidx.compose.ui.geometry.Offset(w*.10f,h*.16f), androidx.compose.ui.geometry.Offset(w*.90f,h*.16f), strokeWidth=3f)
        drawLine(Color(0xFFB8D5C7), androidx.compose.ui.geometry.Offset(w*.50f,h*.08f), androidx.compose.ui.geometry.Offset(w*.50f,h*.23f), strokeWidth=3f)
        drawCircle(Color.White, h*.09f, androidx.compose.ui.geometry.Offset(w*.50f,h*.13f), style=Stroke(width=3f))
        drawLine(Orange, androidx.compose.ui.geometry.Offset(w*.50f,h*.13f), androidx.compose.ui.geometry.Offset(w*.54f,h*.09f), strokeWidth=3f)
    }
}

@Composable private fun SectionTitle(text: String) {
    Text(text, color = Forest, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.padding(top = 4.dp))
}

@Composable private fun SmartField(
    label: String, value: String, onValue: (String) -> Unit,
    onMic: () -> Unit, onPhoto: () -> Unit
) {
    OutlinedTextField(
        value = value, onValueChange = onValue, modifier = Modifier.fillMaxWidth(),
        label = { Text(label, fontSize = 12.sp) }, singleLine = true, shape = RoundedCornerShape(12.dp),
        trailingIcon = {
            Row {
                IconButton(onClick = onMic) { Icon(Icons.Default.Mic, contentDescription = "إدخال صوتي") }
                IconButton(onClick = onPhoto) { Icon(Icons.Default.CameraAlt, contentDescription = "قراءة صورة") }
            }
        }
    )
}

@Composable private fun SmartWeightInput(
    label: String, value: String, onValue: (String) -> Unit,
    onMic: () -> Unit, onPhoto: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(label, color = Forest, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = value, onValueChange = onValue, modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 23.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                placeholder = { Text("أدخل الوزن المستخرج من البون") },
                suffix = { Text("قنطار") },
                trailingIcon = {
                    Row {
                        IconButton(onClick = onMic) { Icon(Icons.Default.Mic, contentDescription = "إدخال الوزن صوتياً") }
                        IconButton(onClick = onPhoto) { Icon(Icons.Default.CameraAlt, contentDescription = "قراءة صورة الوزن") }
                    }
                }
            )
            Text(if (value.isNotBlank() && value.toDecimalQ() > 0)
                "${(value.toDecimalQ() * 100).fmt()} كغ • ${numberInDzWords(value.toDecimalQ())} قنطار"
                else "لا توجد قيمة وزن مدخلة", color = Color.Gray, fontSize = 11.sp)
        }
    }
}

@Composable private fun ActionButton(
    label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier, color: Color = Forest, onClick: () -> Unit
) {
    Button(onClick = onClick, modifier = modifier.heightIn(min = 50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color),
        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp), shape = RoundedCornerShape(13.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.sp)
    }
}

@Composable private fun SummaryRow(label: String, q: Double, highlight: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = if (highlight) Forest else Color.DarkGray, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal)
        Text("${q.fmt()} ق • ${(q * 100).fmt()} كغ", color = if (highlight) Forest else Color.Black, fontWeight = FontWeight.Bold)
    }
}
@Composable private fun TableHeader() {
    Row(Modifier.fillMaxWidth().background(Forest).padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("البيان", color = Color.White); Text("قنطار", color = Color.White); Text("كيلوغرام", color = Color.White)
    }
}
@Composable private fun ConversionRow(label: String, q: Double) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp); Text(q.fmt(), fontWeight = FontWeight.Bold); Text((q * 100).fmt(), fontWeight = FontWeight.Bold)
    }
    Divider()
}

private fun normalizeText(s: String): String {
    val decomposed = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    return decomposed.replace(Regex("\\p{Mn}+"), "")
        .replace("œ", "oe").replace("°", " ").replace("№", " ")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ").trim()
}

private fun normalizeDigits(s: String): String {
    val map = mapOf('٠' to '0','١' to '1','٢' to '2','٣' to '3','٤' to '4','٥' to '5','٦' to '6','٧' to '7','٨' to '8','٩' to '9',
        '۰' to '0','۱' to '1','۲' to '2','۳' to '3','۴' to '4','۵' to '5','۶' to '6','۷' to '7','۸' to '8','۹' to '9')
    return s.map { map[it] ?: it }.joinToString("").replace('٫', '.').replace(',', '.')
}

private fun findNumber(s: String): String? {
    val normalized = normalizeDigits(s)
    val pattern = Regex("(?<![A-Za-z])(?:[0-9]{1,3}(?:[ \\u00A0][0-9]{3})+|[0-9]{1,8})(?:[.,][0-9]{1,3})?(?![0-9])")
    return pattern.find(normalized)?.value?.replace(" ", "")?.replace("\u00A0", "")
}


private fun extractReceiptNumber(
    text: String,
    ocrLines: List<OcrLineInfo>,
    labels: List<String>,
    allowLongIdentifier: Boolean
): String? {
    // First use OCR geometry: a handwritten value may be in a separate OCR line
    // but horizontally aligned with its printed French label.
    if (ocrLines.isNotEmpty()) {
        val normalizedLabels = labels.map(::normalizeText).filter { it.isNotBlank() }
        val allFieldLabels = listOf(
            "poids vide", "poids a vide", "tare", "poids plein", "poids charge",
            "poids total", "poids net", "n serie", "numero", "ticket", "montant",
            "date", "nom du vehicule", "vehicule", "chauffeur", "conducteur",
            "camion", "matricule", "immatriculation"
        ).map(::normalizeText)

        val labelLines = ocrLines.filter { line ->
            val n = normalizeText(line.text)
            normalizedLabels.any { n.contains(it) }
        }

        for (labelLine in labelLines) {
            val labelCenterY = (labelLine.top + labelLine.bottom) / 2
            val labelHeight = (labelLine.bottom - labelLine.top).coerceAtLeast(1)
            val maxDistance = maxOf(70, labelHeight * 3)
            val candidates = ocrLines.mapNotNull { candidate ->
                if (candidate === labelLine) return@mapNotNull null
                val candidateNorm = normalizeText(candidate.text)
                if (allFieldLabels.any { candidateNorm.contains(it) }) return@mapNotNull null
                val number = findNumber(candidate.text) ?: return@mapNotNull null
                val digits = normalizeDigits(number).filter(Char::isDigit)
                if (digits.isEmpty()) return@mapNotNull null
                if (!allowLongIdentifier && digits.length > 7) return@mapNotNull null
                if (allowLongIdentifier && digits.length > 12) return@mapNotNull null
                val candidateCenterY = (candidate.top + candidate.bottom) / 2
                val distance = kotlin.math.abs(candidateCenterY - labelCenterY)
                if (distance > maxDistance) return@mapNotNull null
                Triple(number, distance, candidate.left)
            }.sortedWith(compareBy<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })

            val nearest = candidates.firstOrNull()?.first
            if (nearest != null) {
                if (allowLongIdentifier) return nearest
                val parsed = nearest.replace(',', '.').toDoubleOrNull() ?: continue
                if (parsed <= 0.0 || parsed > 1_000_000.0) continue
                val context = normalizeText(labelLine.text + " " + nearest)
                val asQuintal = if (parsed >= 1000.0 || Regex("\\bkg\\b|kilogram|kilogramme|kilo").containsMatchIn(context)) parsed / 100.0 else parsed
                if (asQuintal <= 1000.0) {
                    return String.format(Locale.US, "%.3f", asQuintal).trimEnd('0').trimEnd('.')
                }
            }
        }
    }

    // Fallback for OCR engines that return a single combined text line.
    return extractLabeledNumber(text, labels, allowLongIdentifier)
}

private fun extractLabeledNumber(text: String, labels: List<String>, allowLongIdentifier: Boolean): String? {
    val lines = text.replace('\r', '\n').lines().map { it.trim() }.filter { it.isNotBlank() }
    val normalizedLabels = labels.map(::normalizeText).filter { it.isNotBlank() }
    val allLabels = listOf(
        "poids vide", "poids a vide", "tare", "poids plein", "poids charge", "poids total", "poids net",
        "n serie", "numero", "ticket", "montant", "date", "nom du vehicule", "vehicule", "chauffeur",
        "conducteur", "camion", "matricule", "immatriculation", "الوزن الفارغ", "الوزن المحمل", "رقم الوصل"
    ).map(::normalizeText)

    for (i in lines.indices) {
        val normalizedLine = normalizeText(lines[i])
        val matchedLabel = normalizedLabels.firstOrNull { normalizedLine.contains(it) } ?: continue
        val afterLabel = normalizedLine.substringAfter(matchedLabel, "").trim()
        val candidates = buildList {
            if (afterLabel.isNotBlank()) add(lines[i].substringAfter(':', "").trim().ifBlank { lines[i] })
            else add(lines[i])
            if (i + 1 < lines.size && allLabels.none { normalizeText(lines[i + 1]).contains(it) }) add(lines[i + 1])
        }
        for (candidate in candidates) {
            val number = findNumber(candidate) ?: continue
            val digits = normalizeDigits(number).filter { it.isDigit() }
            if (!allowLongIdentifier && digits.length > 7) continue
            if (allowLongIdentifier && digits.length > 12) continue
            if (!allowLongIdentifier) {
                val context = normalizeText(lines[i] + " " + (lines.getOrNull(i + 1) ?: ""))
                val parsed = number.replace(',', '.').toDoubleOrNull() ?: continue
                if (parsed <= 0.0 || parsed > 1000000.0) continue
                val asQuintal = if (parsed >= 1000.0 || Regex("\\bkg\\b|kilogram|kilogramme|kilo").containsMatchIn(context)) parsed / 100.0 else parsed
                if (asQuintal > 1000.0) continue
                return String.format(Locale.US, "%.3f", asQuintal).trimEnd('0').trimEnd('.')
            }
            return number
        }
    }
    return null
}

private fun extractTextValue(text: String, labels: List<String>): String? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
    val normalizedLabels = labels.map(::normalizeText).sortedByDescending { it.length }
    val stopLabels = listOf(
        "date", "nom du vehicule", "vehicule", "camion", "matricule", "immatriculation", "chauffeur",
        "conducteur", "driver", "poids vide", "poids plein", "poids net", "poids total", "n serie", "numero", "montant"
    ).map(::normalizeText)
    for (i in lines.indices) {
        val normalized = normalizeText(lines[i])
        val label = normalizedLabels.firstOrNull { normalized.contains(it) } ?: continue
        val afterColon = lines[i].substringAfter(':', "").trim()
        if (afterColon.isNotBlank() && findNumber(afterColon) == null) return afterColon.take(60)
        if (i + 1 < lines.size) {
            val next = lines[i + 1]
            val nextNorm = normalizeText(next)
            if (next.length in 2..60 && findNumber(next) == null && stopLabels.none { nextNorm.contains(it) }) return next
        }
        // Never use a generic "Nom" label: it can match "Nom du Véhicule" and mislabel the driver.
        if (label == "nom") continue
    }
    return null
}

private fun parseSpokenWeight(raw: String): String? {
    val normalized = normalizeDigits(raw).lowercase(Locale.ROOT).replace('٫', '.')
    Regex("[0-9]+(?:\\.[0-9]+)?").find(normalized)?.let { return it.value }
    val words = normalized.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace("كيلوغرام", "كيلو").replace("كيلوجرام", "كيلو")
        .split(Regex("\\s+")).filter { it.isNotBlank() && it !in setOf("قنطار","قناطير","كيلو","من","و") }
    if (words.isEmpty()) return null
    val decimalAt = words.indexOfFirst { it in setOf("فاصلة","ونص","ونصف") }
    val wholeWords = if (decimalAt >= 0) words.take(decimalAt) else words
    val fractionWords = if (decimalAt >= 0) words.drop(decimalAt + 1) else emptyList()
    val small = mapOf("صفر" to 0,"واحد" to 1,"واحدة" to 1,"زوج" to 2,"اثنين" to 2,"ثنين" to 2,"ثلاثة" to 3,"ثلاث" to 3,"ربعة" to 4,"اربعة" to 4,"خمسة" to 5,"خمس" to 5,"ستة" to 6,"ست" to 6,"سبعة" to 7,"سبع" to 7,"ثمانية" to 8,"ثمان" to 8,"تسعة" to 9,"تسع" to 9)
    val teens = mapOf("عشرة" to 10,"عشر" to 10,"حداش" to 11,"احداش" to 11,"طناش" to 12,"اثناش" to 12,"ثلطاش" to 13,"ثلاثتاش" to 13,"ربعتاش" to 14,"خمستاش" to 15,"ستاش" to 16,"سبعتاش" to 17,"ثمانتاش" to 18,"تسعتاش" to 19)
    val tens = mapOf("عشرين" to 20,"ثلاثين" to 30,"ربعين" to 40,"اربعين" to 40,"خمسين" to 50,"ستين" to 60,"سبعين" to 70,"ثمانين" to 80,"تسعين" to 90)
    val hundreds = mapOf("مية" to 100,"مئة" to 100,"ميه" to 100,"ميتين" to 200,"ثلاثمية" to 300,"ربعمية" to 400,"اربعمية" to 400,"خمسمية" to 500,"ستمية" to 600,"سبعمية" to 700,"ثمانمية" to 800,"تسعمية" to 900)
    fun parsePart(part: List<String>): Int? {
        if (part.isEmpty()) return 0
        var total = 0; var current = 0
        for (w in part) when {
            w in small -> current += small[w]!!
            w in teens -> current += teens[w]!!
            w in tens -> current += tens[w]!!
            w in hundreds -> current += hundreds[w]!!
            w == "الف" -> { total += maxOf(1,current)*1000; current=0 }
            else -> return null
        }
        return total+current
    }
    val whole = parsePart(wholeWords) ?: return null
    if (decimalAt < 0) return whole.toString()
    val fraction = parsePart(fractionWords) ?: return null
    if (fraction !in 0..99) return null
    return String.format(Locale.US, "%d.%02d", whole, fraction)
}

private fun String.toDecimalQ(): Double = normalizeDigits(this).toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
private fun Double.fmt(): String = if (this % 1.0 == 0.0) String.format(Locale.US, "%.0f", this) else String.format(Locale.US, "%.2f", this)

private fun numberInDzWords(value: Double): String {
    val whole = value.toInt().coerceAtLeast(0)
    val kg = ((value - whole) * 100).toInt().coerceIn(0, 99)
    return if (kg == 0) intWords(whole) else "${intWords(whole)} و ${intWords(kg)} كيلو"
}
private fun intWords(n: Int): String {
    val ones = listOf("صفر","واحد","زوج","ثلاثة","ربعة","خمسة","ستة","سبعة","ثمانية","تسعة")
    val teens = listOf("عشرة","حداش","طناش","ثلطاش","ربعتاش","خمستاش","ستاش","سبعتاش","ثمانتاش","تسعتاش")
    val tens = listOf("","","عشرين","ثلاثين","ربعين","خمسين","ستين","سبعين","ثمانين","تسعين")
    if (n < 10) return ones[n]
    if (n < 20) return teens[n-10]
    if (n < 100) { val u=n%10; return if(u==0)tens[n/10] else "${ones[u]} و ${tens[n/10]}" }
    if (n < 1000) { val h=n/100; val r=n%100; val hw=when(h){1->"مية";2->"ميتين";else->"${ones[h]} مية"}; return if(r==0)hw else "$hw و ${intWords(r)}" }
    if (n < 10000) { val t=n/1000; val r=n%1000; val tw=when(t){1->"ألف";2->"ألفين";else->"${ones[t]} آلاف"}; return if(r==0)tw else "$tw و ${intWords(r)}" }
    return n.toString()
}

private fun loadRecords(context: android.content.Context): List<WeighRecord> = try {
    val raw = context.getSharedPreferences("weighbridge", 0).getString("records", "[]") ?: "[]"
    val a = JSONArray(raw)
    (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        WeighRecord(
            id = o.optString("id", "legacy-$i"), date = o.optString("date"), truck = o.optString("truck"),
            serial = o.optString("serial"), driver = o.optString("driver"), cargo = o.optString("cargo"),
            emptyQ = o.optDouble("empty"), loadedQ = o.optDouble("loaded"), netQ = o.optDouble("net"),
            receipt = o.optString("receipt")
        )
    }
} catch (_: Exception) { emptyList() }

private fun saveRecords(context: android.content.Context, records: List<WeighRecord>) {
    val a = JSONArray()
    records.take(2000).forEach { r ->
        a.put(JSONObject().put("id",r.id).put("date",r.date).put("truck",r.truck).put("serial",r.serial)
            .put("driver",r.driver).put("cargo",r.cargo).put("empty",r.emptyQ).put("loaded",r.loadedQ)
            .put("net",r.netQ).put("receipt",r.receipt))
    }
    context.getSharedPreferences("weighbridge", 0).edit().putString("records", a.toString()).apply()
}

private fun recordsToJson(records: List<WeighRecord>): String {
    val a = JSONArray()
    records.forEach { r ->
        a.put(JSONObject().put("id",r.id).put("date",r.date).put("truck",r.truck).put("serial",r.serial)
            .put("driver",r.driver).put("cargo",r.cargo).put("empty_q",r.emptyQ).put("loaded_q",r.loadedQ)
            .put("net_q",r.netQ).put("receipt_text",r.receipt))
    }
    return a.toString(2)
}
private fun recordsToCsv(records: List<WeighRecord>): String {
    fun q(s: String) = "\"" + s.replace("\"","\"\"") + "\""
    val rows = mutableListOf("ID,Date,Truck,Serial,Driver,Cargo,Empty_Q,Loaded_Q,Net_Q,Receipt")
    records.forEach { r ->
        rows.add(listOf(r.id,r.date,r.truck,r.serial,r.driver,r.cargo,r.emptyQ.toString(),r.loadedQ.toString(),r.netQ.toString(),r.receipt)
            .joinToString(",") { q(it) })
    }
    return "\uFEFF" + rows.joinToString("\r\n")
}
private fun writePdf(output: java.io.OutputStream, records: List<WeighRecord>) {
    val pdf = PdfDocument()
    val paint = Paint().apply { textSize = 11f; color = android.graphics.Color.BLACK }
    val title = Paint().apply { textSize = 17f; isFakeBoldText = true; color = android.graphics.Color.rgb(20,92,67) }
    var pageNumber = 1
    val pageInfo = PdfDocument.PageInfo.Builder(595, 842, pageNumber).create()
    var page = pdf.startPage(pageInfo)
    var canvas = page.canvas
    var y = 48f
    canvas.drawText("AGRO WEIGHBRIDGE PRO - Weighing Records", 35f, y, title)
    y += 30f
    records.forEachIndexed { index, r ->
        if (y > 790f) {
            pdf.finishPage(page)
            pageNumber += 1
            page = pdf.startPage(PdfDocument.PageInfo.Builder(595,842,pageNumber).create())
            canvas = page.canvas; y = 45f
        }
        canvas.drawText("${index+1}. ${r.date} | Truck: ${r.truck} | Ticket: ${r.serial}", 35f, y, paint); y += 17f
        canvas.drawText("Driver: ${r.driver} | Cargo: ${r.cargo}", 48f, y, paint); y += 17f
        canvas.drawText("Empty: ${r.emptyQ} Q | Loaded: ${r.loadedQ} Q | Net: ${r.netQ} Q", 48f, y, paint); y += 22f
    }
    pdf.finishPage(page)
    pdf.writeTo(output)
    pdf.close()
}
