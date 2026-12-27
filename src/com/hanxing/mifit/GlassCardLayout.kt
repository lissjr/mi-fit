package com.hanxing.mifit

import android.content.Context
import android.graphics.Outline
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Java 卡片的实时玻璃外壳。
 *
 * 对外保持 LinearLayout API；内部结构为：
 * GlassCardLayout -> LiquidGlass -> 业务 content。
 * LiquidGlass 会抓取并模糊卡片身后的页面内容，业务子 View 仍绘制在玻璃层上方。
 */
class GlassCardLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val glass = LiquidGlass(context)
    private lateinit var content: LinearLayout

    private var radiusDp = 18f
    private var tone = Glass.TONE_NORMAL
    private var boot = true

    init {
        super.setOrientation(VERTICAL)
        super.setElevation(0f)
        super.setTranslationZ(0f)
        super.setClipToOutline(true)
        super.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = radiusDp * resources.displayMetrics.density
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }

        content = LinearLayout(context)
        content.orientation = VERTICAL
        content.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        content.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        content.setPadding(
            super.getPaddingLeft(),
            super.getPaddingTop(),
            super.getPaddingRight(),
            super.getPaddingBottom()
        )
        super.setPadding(0, 0, 0, 0)

        glass.setRadiusDp(radiusDp)
        glass.addView(
            content,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        super.addView(
            glass,
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        boot = false
        applyMaterial()
    }

    fun setGlassRadiusDp(dp: Float) {
        radiusDp = dp
        glass.setRadiusDp(dp)
        invalidateOutline()
    }

    fun setGlassTone(value: Int) {
        tone = value
        applyMaterial()
    }

    override fun setOrientation(orientation: Int) {
        content.orientation = orientation
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        if (::content.isInitialized) {
            content.setPadding(left, top, right, bottom)
        } else {
            super.setPadding(left, top, right, bottom)
        }
    }

    override fun setPaddingRelative(start: Int, top: Int, end: Int, bottom: Int) {
        if (::content.isInitialized) {
            content.setPaddingRelative(start, top, end, bottom)
        } else {
            super.setPaddingRelative(start, top, end, bottom)
        }
    }

    override fun setBackground(background: android.graphics.drawable.Drawable?) {
        if (background is Glass) {
            radiusDp = background.radiusPx / resources.displayMetrics.density
            tone = background.tone
            invalidateOutline()
            if (tone == Glass.TONE_STACK) {
                glass.setMaterialEnabled(false)
                glass.setCaptureEnabled(false)
                super.setBackground(background)
            } else {
                glass.setMaterialEnabled(true)
                applyMaterial()
                super.setBackground(null)
            }
            return
        }
        super.setBackground(background)
    }

    private fun applyMaterial() {
        glass.setRadiusDp(radiusDp)
        glass.setCaptureEnabled(tone != Glass.TONE_STACK)
        when (tone) {
            Glass.TONE_STACK -> {
                // 账号堆叠卡存在上下层文字重叠，底色保持近不透明；边缘仍保留玻璃高光。
                glass.setBlurDp(18f)
                glass.setTint(0xFFF8FCFF.toInt(), 0xFFEDF4F8.toInt())
            }
            Glass.TONE_ORANGE -> {
                glass.setBlurDp(14f)
                glass.setTint(0x99FFF1DC.toInt(), 0x80FFD6B2.toInt())
            }
            Glass.TONE_DIALOG -> {
                glass.setBlurDp(22f)
                glass.setTint(0xCCF8FDFF.toInt(), 0xB3E0EDF6.toInt())
            }
            Glass.TONE_BAR -> {
                glass.setBlurDp(20f)
                glass.setTint(0x8CF2FAFF.toInt(), 0x73D2E5F1.toInt())
            }
            else -> {
                // 与底部 Kyant 玻璃同一冷白方向；卡片文字更密，alpha 比底栏略高。
                glass.setBlurDp(10f)
                glass.setTint(0x8CF8FCFF.toInt(), 0x66DCE9F3.toInt())
            }
        }
    }

    override fun addView(child: View?) {
        if (boot) super.addView(child) else content.addView(child)
    }

    override fun addView(child: View?, index: Int) {
        if (boot) super.addView(child, index) else content.addView(child, index)
    }

    override fun addView(child: View?, width: Int, height: Int) {
        if (boot) super.addView(child, width, height) else content.addView(child, width, height)
    }

    override fun addView(child: View?, params: ViewGroup.LayoutParams?) {
        if (boot) super.addView(child, params) else content.addView(child, params)
    }

    override fun addView(child: View?, index: Int, params: ViewGroup.LayoutParams?) {
        if (boot) super.addView(child, index, params) else content.addView(child, index, params)
    }

    override fun removeView(view: View?) {
        content.removeView(view)
    }

    override fun removeViewAt(index: Int) {
        content.removeViewAt(index)
    }

    override fun removeAllViews() {
        content.removeAllViews()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measureChild(glass, widthMeasureSpec, heightMeasureSpec)
        val width = resolveSize(
            paddingLeft + paddingRight + glass.measuredWidth,
            widthMeasureSpec
        )
        val height = resolveSize(
            paddingTop + paddingBottom + glass.measuredHeight,
            heightMeasureSpec
        )
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top
        glass.layout(
            paddingLeft,
            paddingTop,
            width - paddingRight,
            height - paddingBottom
        )
    }
}
