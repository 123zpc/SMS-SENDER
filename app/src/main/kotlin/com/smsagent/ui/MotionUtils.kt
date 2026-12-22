package com.smsagent.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator

object MotionUtils {

    fun isAnimationEnabled(): Boolean {
        return ValueAnimator.areAnimatorsEnabled()
    }

    /**
     * Attaches a subtle tactile press-down (scale 0.97) and spring-release bounce
     * without interfering with normal click handling.
     */
    fun attachPressSpring(view: View) {
        view.setOnTouchListener { v, event ->
            if (!isAnimationEnabled()) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.965f)
                        .scaleY(0.965f)
                        .setDuration(90L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                }
            }
            false
        }
    }

    /**
     * Creates a gentle infinite breathing pulse for online status dots.
     */
    fun createPulseAnimator(view: View): ObjectAnimator {
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.32f, 0.85f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.32f, 0.85f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 0.45f, 1.0f, 0.45f)
        return ObjectAnimator.ofPropertyValuesHolder(view, scaleX, scaleY, alpha).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
    }

    /**
     * Smoothly transitions between tab views with crossfade and a subtle 12dp slide.
     */
    fun transitionTab(outgoing: View?, incoming: View, slideRight: Boolean) {
        if (outgoing == incoming) return

        val density = incoming.resources.displayMetrics.density
        val offset = 12f * density * if (slideRight) 1f else -1f

        if (!isAnimationEnabled()) {
            outgoing?.visibility = View.GONE
            outgoing?.alpha = 1f
            outgoing?.translationX = 0f
            incoming.visibility = View.VISIBLE
            incoming.alpha = 1f
            incoming.translationX = 0f
            return
        }

        outgoing?.animate()?.cancel()
        incoming.animate().cancel()

        outgoing?.apply {
            if (visibility == View.VISIBLE) {
                animate()
                    .alpha(0f)
                    .translationX(-offset * 0.6f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            visibility = View.GONE
                            alpha = 1f
                            translationX = 0f
                        }
                    })
                    .start()
            } else {
                visibility = View.GONE
            }
        }

        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = offset
        incoming.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .setListener(null)
            .start()
    }

    /**
     * Staggers direct visible children upward fade-in for crisp entrance choreography.
     */
    fun staggerReveal(container: android.view.ViewGroup, baseDelayMs: Long = 35L) {
        if (!isAnimationEnabled()) return
        val density = container.resources.displayMetrics.density
        var visibleIdx = 0
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            child.animate().cancel()
            child.alpha = 0f
            child.translationY = 10f * density
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(visibleIdx * baseDelayMs)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            visibleIdx++
        }
    }
}
