package com.reniyas.justonemore

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.NotificationManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import kotlin.math.roundToInt

internal class TallyIntro(private val style: ScreenStyle, private val root: FrameLayout) {
    private var animator: ValueAnimator? = null
    private var sound: SoundPool? = null
    val running get() = animator != null

    fun play(target: View, withSound: Boolean, onFinished: () -> Unit) {
        if (running || !ValueAnimator.areAnimatorsEnabled() || target.width == 0) return
        val origin = IntArray(2).also(root::getLocationInWindow)
        val destination = IntArray(2).also(target::getLocationInWindow)
        val endX = destination[0] - origin[0] + target.width / 2f
        val endY = destination[1] - origin[1] + target.height / 2f
        val layer = IntroLayer(root.context, endX, endY, target.width.toFloat())
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        val timeline = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_040L
            interpolator = LinearInterpolator()
            addUpdateListener { layer.progress = it.animatedFraction }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.removeView(layer)
                    animator = null
                    releaseSound()
                    onFinished()
                }
            })
        }
        animator = timeline
        timeline.start()
        if (withSound) playSound()
    }

    fun cancel() {
        animator?.cancel()
        releaseSound()
    }

    private fun playSound() {
        val context = root.context
        val audio = context.getSystemService(AudioManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.isMusicActive ||
            audio.getStreamVolume(AudioManager.STREAM_SYSTEM) == 0 ||
            notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        ) return
        val pool = SoundPool.Builder()
            .setMaxStreams(1)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        sound = pool
        pool.setOnLoadCompleteListener { loaded, id, status ->
            if (loaded == sound && running && status == 0) {
                loaded.play(id, .30f, .30f, 1, 0, 1f)
            }
        }
        pool.load(context, R.raw.tally_chime, 1)
    }

    private fun releaseSound() {
        sound?.release()
        sound = null
    }

    private inner class IntroLayer(
        context: Context,
        private val endX: Float,
        private val endY: Float,
        private val endSize: Float
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = PathMeasure(Path().apply { addArc(RectF(53f, 53f, 203f, 203f), -44f, 314f) }, false)
        private val tally = PathMeasure(Path().apply { moveTo(105f, 112f); lineTo(129f, 91f); lineTo(129f, 166f) }, false)
        private val segment = Path()
        var progress = 0f
            set(value) {
                field = value
                invalidate()
            }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val travel = ease((progress - .59f) / .41f)
            val x = interpolate(width / 2f, endX, travel)
            val y = interpolate(height * .45f, endY, travel)
            val size = interpolate(style.dp(110).toFloat(), endSize, travel)
            paint.color = style.background
            paint.alpha = ((1f - travel) * 255).roundToInt()
            paint.style = Paint.Style.FILL
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

            canvas.save()
            canvas.translate(x - size / 2f, y - size / 2f)
            canvas.scale(size / 256f, size / 256f)
            paint.color = style.panel
            canvas.drawRoundRect(0f, 0f, 256f, 256f, 62f, 62f, paint)
            paint.color = style.accent
            paint.strokeWidth = 16f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.style = Paint.Style.STROKE
            drawPath(canvas, ring, ease(progress / .41f))
            drawPath(canvas, tally, ease((progress - .30f) / .27f))
            canvas.restore()
        }

        private fun drawPath(canvas: Canvas, path: PathMeasure, amount: Float) {
            segment.reset()
            if (path.getSegment(0f, path.length * amount, segment, true)) {
                canvas.drawPath(segment, paint)
            }
        }

        private fun ease(value: Float): Float {
            val t = value.coerceIn(0f, 1f)
            return t * t * (3 - 2 * t)
        }

        private fun interpolate(start: Float, end: Float, progress: Float) = start + (end - start) * progress
    }
}
