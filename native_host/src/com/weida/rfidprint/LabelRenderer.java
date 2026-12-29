package com.weida.rfidprint;

import com.dothantech.lpapi.LPAPI;

/**
 * Native label layout (all coordinates in millimetres).
 * One label = title + up to four API field rows, with the QR placed at the
 * template's configured row position (default: after 耳标号, before 电话号码).
 * Optional footer (print time / serial / EPC) is kept for custom templates.
 */
public final class LabelRenderer {
    private LabelRenderer() { }

    public static boolean draw(LPAPI api, LabelData d, double w, double h) {
        if (w < 10) w = 40;
        if (h < 10) h = 60;

        double padX = Math.max(1.2, Math.min(1.8, w * 0.045));
        double usableW = w - 2 * padX;
        boolean ok = true;

        // ---- title ----
        String title = sanitize(d.title);
        if (title.length() == 0) title = "标签";
        double titleFont = fitFont(title, usableW, d.titleSizeMm > 0 ? d.titleSizeMm : 3.4, 1.4);
        String fittedTitle = fitString(title, titleFont, usableW);
        double titleX = padX;
        double titleW = usableW;
        double estimatedTitleW = estimateWidthMm(fittedTitle, titleFont);
        if (d.titleAlign == 1 && estimatedTitleW < usableW) {
            titleX = padX + (usableW - estimatedTitleW) / 2.0;
            titleW = estimatedTitleW;
        } else if (d.titleAlign == 2 && estimatedTitleW < usableW) {
            titleX = padX + usableW - estimatedTitleW;
            titleW = estimatedTitleW;
        }
        ok &= api.drawTextRegular(fittedTitle,
                titleX, 1.9, titleW, 4.9, titleFont, d.titleBold ? 1 : 0);
        ok &= api.drawLine(padX, 7.6, w - padX, 7.6, 0.25);

        // ---- footer: optional time / serial / EPC ----
        boolean showFooter = d.showTime || d.showEpc;
        if (d.showTime) {
            String timeLine = sanitize("打印: " + d.printTime + "    NO." + d.serialNo);
            double timeFont = fitFont(timeLine, usableW, 1.8, 1.2);
            ok &= api.drawTextRegular(fitString(timeLine, timeFont, usableW),
                    padX, h - 9.9, usableW, 3.0, timeFont, 0);
        }
        if (d.showEpc) {
            String epcLine = sanitize("EPC: " + d.epc);
            double epcFont = fitFont(epcLine, usableW, 2.2, 1.4);
            ok &= api.drawTextRegular(fitString(epcLine, epcFont, usableW),
                    padX, h - 6.2, usableW, 3.5, epcFont, 1);
        }

        double dividerBottom = showFooter ? h - 10.9 : h - 1.6;
        ok &= api.drawLine(padX, dividerBottom, w - padX, dividerBottom, 0.2);

        // ---- middle: text rows with the QR inserted at d.qrAfterRow ----
        double contentTop = Math.max(8.2, 8.6 + d.contentOffsetYmm);
        double contentBottom = dividerBottom - 0.8;
        if (contentBottom <= contentTop + 4) contentBottom = contentTop + 4;
        int limit = Math.min(4, d.fields.size());
        int count = 0;
        for (int i = 0; i < limit; i++) {
            String[] f = d.fields.get(i);
            if (f != null && sanitize(f[1]).length() > 0) count++;
        }
        double avail = Math.max(1.0, contentBottom - contentTop);

        String qrText = sanitize(d.qr);
        boolean wantQr = d.showQr && qrText.length() > 0;
        double qrSize = 0;
        if (wantQr) {
            double wantedQr = d.qrSizeMm > 0 ? d.qrSizeMm : 18.0;
            qrSize = Math.min(wantedQr, Math.min(w - 2 * padX - 1.0, avail * 0.62));
            if (qrSize < 5.5) {
                qrSize = 0;
                wantQr = false;
            }
        }
        double qrGap = wantQr ? 1.2 : 0.0;
        double textAvail = Math.max(0.5, avail - qrSize - qrGap);
        double rowPitch = count > 0 ? Math.min(6.4, textAvail / count) : 0.0;
        double used = count * rowPitch + qrSize + qrGap;
        double y = contentTop + Math.max(0.0, (avail - used) / 2.0);
        if (y < contentTop) y = contentTop;

        double labelCol = Math.min(8.6, usableW * 0.25);
        double valueX = padX + labelCol + 0.8;
        double valueW = Math.max(4.0, w - padX - valueX);
        int split = Math.max(0, Math.min(count, d.qrAfterRow));
        int rowIdx = 0;

        for (int i = 0; i < limit; i++) {
            String[] f = d.fields.get(i);
            if (f == null) continue;
            String label = sanitize(f[0]);
            String value = sanitize(f[1]);
            if (value.length() == 0) continue;

            if (wantQr && rowIdx == split) {
                ok &= api.draw2DQRCode(qrText, (w - qrSize) / 2.0, y, qrSize);
                y += qrSize + qrGap;
            }

            double rowY = y;
            y += rowPitch;
            rowIdx++;
            double rowH = Math.min(5.2, Math.max(1.3, rowPitch - 0.45));
            double configuredText = d.textSizeMm > 0 ? d.textSizeMm : 3.4;
            double valueFont = Math.min(configuredText, Math.max(1.25, rowH * 0.68));
            double boxH = Math.min(Math.max(1.0, rowPitch - 0.1), Math.max(rowH, valueFont * 1.45));

            if (label.length() > 0) {
                double labelFont = fitFont(label, labelCol - 0.4, 2.0, 1.15);
                ok &= api.drawTextRegular(fitString(label, labelFont, labelCol - 0.4),
                        padX, rowY, labelCol - 0.2, boxH, labelFont, d.textBold ? 1 : 0);

                valueFont = fitFont(value, valueW, valueFont, 1.25);
                ok &= api.drawTextRegular(fitString(value, valueFont, valueW),
                        valueX, rowY, valueW, boxH, valueFont, d.textBold ? 1 : 0);
            } else {
                valueFont = fitFont(value, usableW, valueFont, 1.25);
                ok &= api.drawTextRegular(fitString(value, valueFont, usableW),
                        padX, rowY, usableW, boxH, valueFont, d.textBold ? 1 : 0);
            }
        }
        if (wantQr && rowIdx == split) {
            ok &= api.draw2DQRCode(qrText, (w - qrSize) / 2.0, y, qrSize);
            y += qrSize + qrGap;
        }
        return ok;
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }

    private static double estimateWidthMm(String text, double fontMm) {
        double units = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ') units += 0.30;
            else if (ch < 128) {
                boolean wide = Character.isUpperCase(ch) || Character.isDigit(ch)
                        || ch == '#' || ch == '%' || ch == '@' || ch == '_' || ch == 'm' || ch == 'w';
                units += wide ? 0.62 : 0.52;
            } else {
                units += 1.0;
            }
        }
        return units * fontMm;
    }

    private static double fitFont(String text, double maxWidthMm, double maxFontMm, double minFontMm) {
        double f = maxFontMm;
        while (f > minFontMm && estimateWidthMm(text, f) > maxWidthMm) f -= 0.1;
        if (f < minFontMm) f = minFontMm;
        return Math.round(f * 100.0) / 100.0;
    }

    private static String fitString(String text, double fontMm, double maxWidthMm) {
        if (estimateWidthMm(text, fontMm) <= maxWidthMm) return text;
        String ell = "…";
        String t = text;
        while (t.length() > 0 && estimateWidthMm(t + ell, fontMm) > maxWidthMm) {
            t = t.substring(0, t.length() - 1);
        }
        return t + ell;
    }
}
