package com.weida.rfidprint;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;

/**
 * Lightweight paper-proportional preview. The QR drawing is deliberately only
 * a deterministic placeholder matrix; it is not a scannable QR encoding.
 */
public class LabelPreviewView extends View {
    private static final int INK = 0xFF17233D;
    private static final int MUTED = 0xFF64748B;
    private static final int BORDER = 0xFFCBD5E1;

    private LabelTemplate template;
    private LabelData raw;
    private LabelData resolved;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF paper = new RectF();

    public LabelPreviewView(Context context) {
        super(context);
        init();
    }

    public LabelPreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public LabelPreviewView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setContentDescription("标签版式预览，二维码仅为不可扫描的占位矩阵");
    }

    /** Applies an editable template to raw API data and shows the resolved result. */
    public void setTemplate(LabelTemplate newTemplate, LabelData newRaw) {
        template = newTemplate == null ? null : newTemplate.copy();
        raw = newRaw == null ? null : newRaw.copy();
        resolved = (template != null || raw != null) ? LabelTemplate.applyTemplate(template, raw) : null;
        refresh();
    }

    /** Shows an already resolved print label. Passing null clears the paper. */
    public void setLabelData(LabelData data) {
        template = null;
        raw = null;
        resolved = data == null ? null : data.copy();
        refresh();
    }

    private void refresh() {
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredWidth = dp(300);
        int measuredWidth = resolveSize(desiredWidth, widthMeasureSpec);
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            measuredWidth = MeasureSpec.getSize(widthMeasureSpec);
        }
        double widthMm = positive(paperWidthMm(), 40);
        double heightMm = positive(paperHeightMm(), 60);
        int desiredHeight = (int) Math.ceil(measuredWidth * heightMm / widthMm) + dp(38);
        desiredHeight = Math.max(dp(220), Math.min(dp(350), desiredHeight));
        int measuredHeight = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(measuredWidth, measuredHeight);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(0xFFF1F5F9);

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(sp(11));
        paint.setColor(MUTED);
        canvas.drawText(resolved == null ? "暂无标签数据" : "版式预览 · QR 为占位矩阵（不可扫描）",
                getWidth() / 2.0f, dp(17), paint);

        float availableWidth = Math.max(1, getWidth() - dp(20));
        float availableHeight = Math.max(1, getHeight() - dp(38));
        double widthMm = positive(paperWidthMm(), 40);
        double heightMm = positive(paperHeightMm(), 60);
        float scale = (float) Math.min(availableWidth / widthMm, availableHeight / heightMm);
        float paperWidth = (float) (widthMm * scale);
        float paperHeight = (float) (heightMm * scale);
        float left = (getWidth() - paperWidth) / 2.0f;
        float top = dp(28) + (availableHeight - paperHeight) / 2.0f;
        paper.set(left, top, left + paperWidth, top + paperHeight);

        paint.setColor(0x16000000);
        canvas.drawRect(left + dp(2), top + dp(3), left + paperWidth + dp(2), top + paperHeight + dp(3), paint);
        paint.setColor(Color.WHITE);
        canvas.drawRect(paper, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, dp(1)));
        paint.setColor(BORDER);
        canvas.drawRect(paper, paint);
        paint.setStyle(Paint.Style.FILL);

        if (resolved == null) {
            paint.setColor(MUTED);
            paint.setTextSize(sp(14));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("空白标签", paper.centerX(), paper.centerY(), paint);
            return;
        }

        int saved = canvas.save();
        canvas.clipRect(paper);
        drawLabel(canvas, resolved, scale);
        canvas.restoreToCount(saved);
    }

    private void drawLabel(Canvas canvas, LabelData data, float scale) {
        float paperWidthMm = (float) positive(paperWidthMm(), 40);
        float padMm = (float) Math.max(1.2, Math.min(1.8, paperWidthMm * 0.045));
        float padX = padMm * scale;
        float left = paper.left + padX;
        float right = paper.right - padX;
        float usableWidth = Math.max(1, right - left);

        float titleSize = (float) positive(titleSizeMm(), 3.4) * scale;
        Paint titlePaint = textPaint(titleSize, titleBold(), INK);
        float titleTop = paper.top + 1.9f * scale;
        String title = sanitize(data.title);
        if (title.length() == 0) title = "标签";
        Paint.Align titleAlignment = titleAlign() == 0 ? Paint.Align.LEFT
                : (titleAlign() == 2 ? Paint.Align.RIGHT : Paint.Align.CENTER);
        titlePaint.setTextAlign(titleAlignment);
        float titleX = titleAlignment == Paint.Align.LEFT ? left
                : (titleAlignment == Paint.Align.RIGHT ? right : (left + right) / 2.0f);
        float titleBaseline = titleTop + titleSize;
        drawFitted(canvas, title, titleX, titleBaseline, usableWidth, titlePaint, Math.max(dp(8), titleSize * 0.52f));

        float dividerY = titleTop + Math.max(4.9f * scale, titleSize * 1.35f);
        paint.setColor(BORDER);
        paint.setStrokeWidth(Math.max(1, 0.2f * scale));
        canvas.drawLine(left, dividerY, right, dividerY, paint);

        float bodySize = (float) positive(textSizeMm(), 2.4) * scale;
        float footerSize = Math.max(dp(7), Math.min(bodySize * 0.65f, 1.6f * scale));
        int footerLines = (data.showTime ? 1 : 0) + (data.showEpc ? 1 : 0);
        float footerHeight = footerLines == 0 ? 0 : footerLines * footerSize * 1.45f + 1.4f * scale;
        float contentBottom = paper.bottom - 1.6f * scale - footerHeight;
        float contentTop = dividerY + 1.0f * scale + (float) contentOffsetYmm() * scale;

        if (footerLines > 0) {
            float footerLine = contentBottom + 0.8f * scale;
            paint.setColor(BORDER);
            paint.setStrokeWidth(Math.max(1, 0.18f * scale));
            canvas.drawLine(left, footerLine, right, footerLine, paint);
            Paint footerPaint = textPaint(footerSize, false, MUTED);
            footerPaint.setTextAlign(Paint.Align.LEFT);
            float footerY = footerLine + footerSize * 1.25f;
            if (data.showTime) {
                String time = sanitize(data.printTime);
                drawFitted(canvas, "打印: " + time + "  NO." + data.serialNo,
                        left, footerY, usableWidth, footerPaint, dp(6));
                footerY += footerSize * 1.45f;
            }
            if (data.showEpc) {
                drawFitted(canvas, "EPC: " + sanitize(data.epc),
                        left, footerY, usableWidth, footerPaint, dp(6));
            }
        }

        ArrayList<String[]> rows = new ArrayList<String[]>();
        int limit = Math.min(LabelTemplate.MAX_ROWS, data.fields.size());
        for (int i = 0; i < limit; i++) {
            String[] field = data.fields.get(i);
            if (field == null || field.length < 2) continue;
            String label = sanitize(field[0]);
            String value = sanitize(field[1]);
            if (value.length() > 0) rows.add(new String[]{label, value});
        }

        float available = contentBottom - contentTop;
        if (available <= 0) return;
        String qrText = sanitize(data.qr);
        boolean wantQr = data.showQr && qrText.length() > 0;
        float qrSide = 0;
        if (wantQr) {
            qrSide = Math.min((float) positive(qrSizeMm(), 18) * scale,
                    Math.min(usableWidth * 0.72f, available * 0.42f));
            if (qrSide < dp(16)) {
                qrSide = 0;
                wantQr = false;
            }
        }
        float qrGap = wantQr ? 1.2f * scale : 0;
        float textAvailable = Math.max(0, available - qrSide - qrGap);
        float desiredPitch = Math.max(bodySize * 1.6f, bodySize + dp(4));
        float rowPitch = rows.isEmpty() ? 0 : Math.max(1, Math.min(desiredPitch, textAvailable / rows.size()));
        float used = rows.size() * rowPitch + qrSide + qrGap;
        float y = contentTop + Math.max(0, (available - used) / 2.0f);
        int split = Math.max(0, Math.min(rows.size(), data.qrAfterRow));
        int rowIndex = 0;

        Paint rowPaint = textPaint(bodySize, textBold(), INK);
        rowPaint.setTextAlign(Paint.Align.LEFT);
        for (String[] row : rows) {
            if (wantQr && rowIndex == split) {
                drawQrPlaceholder(canvas, (left + right - qrSide) / 2.0f, y, qrSide, qrText);
                y += qrSide + qrGap;
            }
            drawRow(canvas, row[0], row[1], left, right, y, rowPitch, rowPaint);
            y += rowPitch;
            rowIndex++;
        }
        if (wantQr && rowIndex == split) {
            drawQrPlaceholder(canvas, (left + right - qrSide) / 2.0f, y, qrSide, qrText);
        }
    }

    private void drawRow(Canvas canvas, String label, String value, float left, float right,
                         float y, float pitch, Paint basePaint) {
        float usable = Math.max(1, right - left);
        Paint.FontMetrics metrics = basePaint.getFontMetrics();
        float baseline = y + (pitch - (metrics.descent - metrics.ascent)) / 2.0f - metrics.ascent;
        if (label.length() == 0) {
            drawFitted(canvas, value, left, baseline, usable, basePaint, Math.max(dp(7), basePaint.getTextSize() * 0.52f));
            return;
        }
        float labelWidth = Math.min(usable * 0.27f, Math.max(usable * 0.20f, 8.6f / 40.0f * usable));
        float gap = Math.max(dp(2), usable * 0.02f);
        drawFitted(canvas, label, left, baseline, labelWidth - gap, basePaint,
                Math.max(dp(7), basePaint.getTextSize() * 0.50f));
        drawFitted(canvas, value, left + labelWidth, baseline, usable - labelWidth, basePaint,
                Math.max(dp(7), basePaint.getTextSize() * 0.52f));
    }

    private void drawQrPlaceholder(Canvas canvas, float x, float y, float side, String text) {
        if (side <= 0) return;
        paint.setColor(Color.WHITE);
        canvas.drawRect(x, y, x + side, y + side, paint);
        final int modules = 21;
        final int quiet = 2;
        float cell = side / (modules + quiet * 2.0f);
        boolean[][] matrix = new boolean[modules][modules];
        int seed = text == null ? 0 : text.hashCode();
        for (int row = 0; row < modules; row++) {
            for (int col = 0; col < modules; col++) {
                if (finderArea(row, col)) continue;
                int value = seed ^ (row * 0x45D9F3B) ^ (col * 0x119DE1F3) ^ ((row + col) * 31);
                value ^= value >>> 16;
                matrix[row][col] = (value & 1) == 0;
            }
        }
        finder(matrix, 0, 0);
        finder(matrix, 0, modules - 7);
        finder(matrix, modules - 7, 0);

        paint.setColor(INK);
        float originX = x + quiet * cell;
        float originY = y + quiet * cell;
        for (int row = 0; row < modules; row++) {
            for (int col = 0; col < modules; col++) {
                if (!matrix[row][col]) continue;
                float px = originX + col * cell;
                float py = originY + row * cell;
                canvas.drawRect(px, py, px + cell + 0.25f, py + cell + 0.25f, paint);
            }
        }

        // An explicit centre badge prevents mistaking this layout hint for encoded data.
        float badgeWidth = side * 0.42f;
        float badgeHeight = Math.max(dp(12), side * 0.18f);
        RectF badge = new RectF(x + (side - badgeWidth) / 2.0f, y + (side - badgeHeight) / 2.0f,
                x + (side + badgeWidth) / 2.0f, y + (side + badgeHeight) / 2.0f);
        paint.setColor(Color.WHITE);
        canvas.drawRect(badge, paint);
        Paint badgeText = textPaint(Math.max(dp(7), side * 0.105f), true, INK);
        badgeText.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = badgeText.getFontMetrics();
        canvas.drawText("QR占位", badge.centerX(), badge.centerY() - (fm.ascent + fm.descent) / 2.0f, badgeText);
    }

    private static boolean finderArea(int row, int col) {
        return (row < 8 && col < 8) || (row < 8 && col >= 13) || (row >= 13 && col < 8);
    }

    private static void finder(boolean[][] matrix, int top, int left) {
        for (int r = 0; r < 7; r++) {
            for (int c = 0; c < 7; c++) {
                boolean edge = r == 0 || r == 6 || c == 0 || c == 6;
                boolean centre = r >= 2 && r <= 4 && c >= 2 && c <= 4;
                matrix[top + r][left + c] = edge || centre;
            }
        }
    }

    private static Paint textPaint(float size, boolean bold, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setColor(color);
        p.setTextSize(Math.max(1, size));
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return p;
    }

    private static void drawFitted(Canvas canvas, String text, float x, float baseline, float maxWidth,
                                   Paint base, float minimumSize) {
        if (text == null || text.length() == 0 || maxWidth <= 0) return;
        Paint p = new Paint(base);
        float original = p.getTextSize();
        float size = original;
        while (size > minimumSize && p.measureText(text) > maxWidth) {
            size = Math.max(minimumSize, size - Math.max(0.5f, original * 0.04f));
            p.setTextSize(size);
        }
        String shown = text;
        if (p.measureText(shown) > maxWidth) {
            String ellipsis = "…";
            int end = shown.length();
            while (end > 0 && p.measureText(shown.substring(0, end) + ellipsis) > maxWidth) end--;
            shown = end <= 0 ? ellipsis : shown.substring(0, end) + ellipsis;
        }
        canvas.drawText(shown, x, baseline, p);
    }

    private double paperWidthMm() {
        return template != null ? template.paperWidthMm : (resolved == null ? 40 : resolved.paperWidthMm);
    }

    private double paperHeightMm() {
        return template != null ? template.paperHeightMm : (resolved == null ? 60 : resolved.paperHeightMm);
    }

    private double titleSizeMm() {
        return template != null ? template.titleSizeMm : (resolved == null ? 3.4 : resolved.titleSizeMm);
    }

    private double textSizeMm() {
        return template != null ? template.textSizeMm : (resolved == null ? 2.4 : resolved.textSizeMm);
    }

    private double qrSizeMm() {
        return template != null ? template.qrSizeMm : (resolved == null ? 18 : resolved.qrSizeMm);
    }

    private double contentOffsetYmm() {
        return template != null ? template.contentOffsetYmm : (resolved == null ? 0 : resolved.contentOffsetYmm);
    }

    private boolean titleBold() {
        return template != null ? template.titleBold : (resolved == null || resolved.titleBold);
    }

    private boolean textBold() {
        return template != null ? template.textBold : (resolved != null && resolved.textBold);
    }

    private int titleAlign() {
        return template != null ? template.titleAlign : (resolved == null ? 1 : resolved.titleAlign);
    }

    private static String sanitize(String value) {
        return value == null ? "" : value.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }

    private static double positive(double value, double fallback) {
        return value > 0 && !Double.isNaN(value) && !Double.isInfinite(value) ? value : fallback;
    }

    private int dp(int value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }

    private int sp(int value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().scaledDensity));
    }
}
