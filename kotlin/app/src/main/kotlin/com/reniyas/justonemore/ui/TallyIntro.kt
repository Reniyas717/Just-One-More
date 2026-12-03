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
    private var sample = 0
    private var soundCueReached = false
    val running get() = animator != null

    fun play(target: View, onFinished: () -> Unit) {
        if (running || !ValueAnimator.areAnimatorsEnabled() || target.width == 0) return
        val origin = IntArray(2).also(root::getLocationInWindow)
        val destination = IntArray(2).also(target::getLocationInWindow)
        val endX = destination[0] - origin[0] + target.width / 2f
        val endY = destination[1] - origin[1] + target.height / 2f
        val layer = IntroLayer(root.context, endX, endY, target.width.toFloat())
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        val timeline = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_160L
            interpolator = LinearInterpolator()
            addUpdateListener {
                layer.progress = it.animatedFraction
                if (!soundCueReached && layer.progress >= SOUND_CUE) {
                    soundCueReached = true
                    playReadySound()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.removeView(layer)
                    animator = null
                    val finishedSound = sound
                    if (finishedSound != null) {
                        root.postDelayed({ if (sound === finishedSound && !running) releaseSound() }, 450L)
                    }
                    onFinished()
                }
            })
        }
        animator = timeline
        timeline.start()
    }

    fun cancel() {
        animator?.cancel()
        releaseSound()
    }

    fun prepareSound() {
        releaseSound()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val context = root.context
        val audio = context.getSystemService(AudioManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val filter = notifications.currentInterruptionFilter
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
            (filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        ) return
        val pool = SoundPool.Builder()
            .setMaxStreams(1)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        sound = pool
        pool.setOnLoadCompleteListener { loaded, id, status ->
            if (loaded === sound && status == 0) {
                sample = id
                playReadySound()
            }
        }
        pool.load(context, R.raw.tally_chime, 1)
    }

    private fun playReadySound() {
        if (!soundCueReached || sample == 0) return
        sound?.play(sample, .75f, .75f, 1, 0, 1f)
        sample = 0
    }

    private fun releaseSound() {
        sound?.release()
        sound = null
        sample = 0
        soundCueReached = false
    }

    private inner class IntroLayer(
        context: Context,
        private val endX: Float,
        private val endY: Float,
        private val endSize: Float
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lines = (0..2).map { line ->
            PathMeasure(Path().apply {
                val y = 80f + line * 48f
                moveTo(64f, y)
                lineTo(128f - line * 16f, y)
            }, false)
        }
        private val shaft = PathMeasure(Path().apply { moveTo(176f, 80f); lineTo(176f, 176f) }, false)
        private val arrow = PathMeasure(Path().apply {
            moveTo(144f, 144f)
            lineTo(176f, 176f)
            lineTo(208f, 144f)
        }, false)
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
            val travel = ease((progress - HANDOFF) / (1f - HANDOFF))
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
            paint.color = 0xFF202123.toInt()
            canvas.drawRoundRect(0f, 0f, 256f, 256f, 62f, 62f, paint)
            paint.color = 0xFF86ACC8.toInt()
            paint.strokeWidth = 16f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.style = Paint.Style.STROKE
            lines.forEachIndexed { index, line ->
                drawPath(canvas, line, ease((progress - .06f * index) / .23f))
            }
            drawPath(canvas, shaft, ease((progress - .21f) / .23f))
            drawPath(canvas, arrow, ease((progress - .36f) / .23f))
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

    private companion object {
        const val HANDOFF = .59f
        // Give the audio output time to start before the logo begins moving.
        const val SOUND_CUE = .49f
    }
}
