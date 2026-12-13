package pt.exemplo.camaraiban

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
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
    private val fundo = Paint().apply { color = Color.argb(180, 0, 0, 0) }

    override fun onDraw(canvas: Canvas) {
        for ((caixa, iban) in pessoas) {
            canvas.drawRect(caixa, moldura)
            val largura = texto.measureText(iban)
            val x = (caixa.exactCenterX() - largura / 2)
                .coerceIn(0f, maxOf(0f, width - largura))
            val y = maxOf(40 * dp, caixa.top - 10 * dp)
            canvas.drawRect(x - 4 * dp, y - 30 * dp, x + largura + 4 * dp, y + 6 * dp, fundo)
            canvas.drawText("IBAN FICTÍCIO", x, y - 16 * dp, texto)
            canvas.drawText(iban, x, y, texto)
        }
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var overlay: Sobreposicao
    private val ibans = mutableMapOf<Int, String>()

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
                // Cada cara mantém o mesmo IBAN enquanto estiver visível.
                ibans.keys.retainAll(caras.mapNotNull { it.trackingId }.toSet())
                overlay.pessoas = caras.map {
                    it.boundingBox to ibans.getOrPut(it.trackingId ?: -1) { ibanFicticio() }
                }
            }
        )
        camara.bindToLifecycle(this)
        preview.controller = camara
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
