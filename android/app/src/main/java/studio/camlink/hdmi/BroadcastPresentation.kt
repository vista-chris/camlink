package studio.camlink.hdmi

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import studio.camlink.R

/**
 * A Presentation on an external display. It renders the direct camera JPEG
 * frames full-screen with no app chrome. Unlike the old WebRTC renderer this
 * path is independent of the broadcast session and works with the phone-hosted
 * camera link.
 */
class BroadcastPresentation(
    context: Context,
    display: Display,
) : Presentation(context, display, R.style.Theme_CamLink) {

    private val image = ImageView(context)
    private val waiting = TextView(context)
    private var current: Bitmap? = null
    private var released = false

    init {
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        image.setBackgroundColor(Color.BLACK)
        waiting.text = context.getString(R.string.waiting_for_video)
        waiting.setTextColor(Color.WHITE)
        waiting.textSize = 22f
        waiting.gravity = Gravity.CENTER
        waiting.setPadding(48, 48, 48, 48)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        root.addView(
            image,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        root.addView(
            waiting,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        setContentView(root)
        window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.systemBars())
                    controller.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    )
            }
        }
    }

    fun updateFrame(frame: Bitmap?) {
        if (released) {
            frame?.recycle()
            return
        }
        current = frame
        image.setImageBitmap(frame)
        waiting.visibility = if (frame == null) View.VISIBLE else View.GONE
    }

    fun hasFrame(): Boolean = current != null

    override fun onStop() {
        current?.let { runCatching { it.recycle() } }
        current = null
        if (!released) released = true
        super.onStop()
    }
}
