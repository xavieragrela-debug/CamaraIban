package pt.exemplo.camaraiban

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.random.Random

/** IBAN português aleatório, com dígitos de controlo válidos. Não corresponde a um titular conhecido. */
fun ibanFicticio(): String {
    // CGD, Millennium bcp, Santander, BPI, Novo Banco
    val banco = listOf("0035", "0033", "0018", "0010", "0007").random()
    val balcaoConta = (1..15).joinToString("") { Random.nextInt(10).toString() }
    val base = banco + balcaoConta
    var resto = 0
    for (c in "${base}00") resto = (resto * 10 + (c - '0')) % 97
    val controlo = (98 - resto).toString().padStart(2, '0')
    return "PT50$base$controlo".chunked(4).joinToString(" ")
}

class Sobreposicao(context: Context) : View(context) {
    var pessoas: List<Pair<Rect, String>> = emptyList()
        set(value) { field = value; invalidate() }

    private val dp = resources.displayMetrics.density
    private val moldura = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 2 * dp
    }
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN; textSize = 13 * dp; typeface = Typeface.MONOSPACE
    }
    private val nota = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY; textSize = 11 * dp
    }
    private val fundo = Paint().apply { color = Color.argb(180, 0, 0, 0) }

    override fun onDraw(canvas: Canvas) {
        for ((caixa, _) in pessoas) canvas.drawRect(caixa, moldura)

        val margem = 4 * dp
        val altura = 51 * dp
        val minTopo = 32 * dp
        val maxTopo = maxOf(minTopo, height - 110 * dp - altura) // deixa o botão livre
        val ocupadas = mutableListOf<RectF>()

        for ((caixa, iban) in pessoas.sortedWith(compareBy({ it.first.top }, { it.first.left }))) {
            // Número ao calhas, fixo para cada IBAN: não analisa o rosto.
            val plano = "Plano Casa: ${Math.floorMod(iban.hashCode(), 101)}% "
            val largura = maxOf(texto.measureText(iban), texto.measureText(plano) + margem + nota.measureText("demo")) + 2 * margem
            val esquerda = (caixa.exactCenterX() - largura / 2)
                .coerceIn(0f, maxOf(0f, width - largura))
            val ideal = (caixa.top - altura - margem).coerceIn(minTopo, maxTopo)

            fun etiqueta(topo: Float) = RectF(esquerda, topo, esquerda + largura, topo + altura)

            // Posições possíveis: a ideal, ou encostada acima/abaixo de outra etiqueta.
            val candidatos = listOf(ideal, minTopo, maxTopo) +
                ocupadas.flatMap { listOf(it.top - altura - margem, it.bottom + margem) }
            val topo = candidatos
                .filter { t -> t in minTopo..maxTopo && ocupadas.none { RectF.intersects(it, etiqueta(t)) } }
                .minByOrNull { abs(it - ideal) } ?: ideal

            val r = etiqueta(topo)
            ocupadas.add(r)

            // Se a etiqueta se afastou da cara, uma linha mostra a quem pertence.
            if (abs(topo - ideal) > margem) {
                val yEtiqueta = if (r.centerY() < caixa.top) r.bottom else r.top
                canvas.drawLine(r.centerX(), yEtiqueta, caixa.exactCenterX(), caixa.top.toFloat(), moldura)
            }
            canvas.drawRect(r, fundo)
            canvas.drawText("IBAN", esquerda + margem, topo + 15 * dp, texto)
            canvas.drawText(iban, esquerda + margem, topo + 30 * dp, texto)
            canvas.drawText(plano, esquerda + margem, topo + 45 * dp, texto)
            canvas.drawText("demo", esquerda + 2 * margem + texto.measureText(plano), topo + 45 * dp, nota)
        }
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var overlay: Sobreposicao
    private class Rosto(var id: Int?, var caixa: Rect, val iban: String, var vistoEm: Long)
    private val memoria = mutableListOf<Rosto>()

    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder().enableTracking().build()
        )
    }

    private val pedirCamara =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) iniciarCamara() else finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        overlay = Sobreposicao(this)
        val botao = Button(this).apply {
            text = "Fotografar"
            setOnClickListener { fotografar() }
        }
        val raiz = FrameLayout(this)
        raiz.addView(preview)
        raiz.addView(overlay)
        raiz.addView(botao, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = (48 * resources.displayMetrics.density).toInt()
        })
        setContentView(raiz)

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) iniciarCamara()
        else pedirCamara.launch(Manifest.permission.CAMERA)
    }

    private fun iniciarCamara() {
        val camara = LifecycleCameraController(this)
        camara.setImageAnalysisAnalyzer(
            mainExecutor,
            MlKitAnalyzer(listOf(detector), CameraController.COORDINATE_SYSTEM_VIEW_REFERENCED, mainExecutor) { r ->
                val caras = r.getValue(detector) ?: emptyList()
                overlay.pessoas = atribuirIbans(caras)
            }
        )
        camara.bindToLifecycle(this)
        preview.controller = camara
    }

    /** Mantém o IBAN de cada rosto, mesmo que o detetor o perca por instantes. */
    private fun atribuirIbans(caras: List<Face>): List<Pair<Rect, String>> {
        val agora = SystemClock.elapsedRealtime()
        memoria.removeAll { agora - it.vistoEm > 3000 }

        val livres = memoria.toMutableList()
        val atribuidos = arrayOfNulls<Rosto>(caras.size)

        // 1.º: rostos que o detetor continua a seguir.
        caras.forEachIndexed { i, cara ->
            val r = livres.firstOrNull { cara.trackingId != null && it.id == cara.trackingId }
            if (r != null) { atribuidos[i] = r; livres.remove(r) }
        }
        // 2.º: rosto que reapareceu perto do sítio onde foi visto.
        caras.forEachIndexed { i, cara ->
            if (atribuidos[i] != null) return@forEachIndexed
            val c = cara.boundingBox
            fun distancia(r: Rosto) =
                hypot((r.caixa.centerX() - c.centerX()).toFloat(), (r.caixa.centerY() - c.centerY()).toFloat())
            val r = livres.filter { distancia(it) < c.width() }.minByOrNull { distancia(it) }
            if (r != null) { atribuidos[i] = r; livres.remove(r) }
        }

        return caras.mapIndexed { i, cara ->
            val r = atribuidos[i]
                ?: Rosto(cara.trackingId, cara.boundingBox, ibanFicticio(), agora).also { memoria.add(it) }
            r.id = cara.trackingId
            r.caixa = cara.boundingBox
            r.vistoEm = agora
            cara.boundingBox to r.iban
        }
    }

    private fun fotografar() {
        val foto = preview.bitmap ?: return
        overlay.draw(Canvas(foto))
        val valores = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "iban_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CamaraIban")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores) ?: return
        contentResolver.openOutputStream(uri)?.use { foto.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        Toast.makeText(this, "Foto guardada", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        detector.close()
    }
}
