package com.weida.rfidprint;

import java.util.ArrayList;
import java.util.List;

/** Data and resolved print layout for exactly one label. */
public class LabelData {
    public String epc = "";
    public String title = "";
    public String qr = "";
    public String printTime = "";
    public int serialNo = 0;
    public boolean showQr = true;
    public boolean showTime = true;
    public boolean showEpc = true;
    /** Draw the QR after this many text rows (0..4); default 3 puts it between 耳标号 and 电话号码. */
    public int qrAfterRow = 0;
    /** Each entry is {label, value}; order is preserved. */
    public final List<String[]> fields = new ArrayList<String[]>();

    // Resolved visual settings copied from LabelTemplate. Zero paper/font values mean automatic.
    public double paperWidthMm = 0;
    public double paperHeightMm = 0;
    public double titleSizeMm = 0;
    public double textSizeMm = 0;
    public double qrSizeMm = 18;
    public double contentOffsetYmm = 0;
    public boolean titleBold = true;
    public boolean textBold = false;
    public int titleAlign = 1;

    /** Deep copy, including editable field rows. */
    public LabelData copy() {
        LabelData d = new LabelData();
        d.epc = epc;
        d.title = title;
        d.qr = qr;
        d.printTime = printTime;
        d.serialNo = serialNo;
        d.showQr = showQr;
        d.showTime = showTime;
        d.showEpc = showEpc;
        d.qrAfterRow = qrAfterRow;
        d.paperWidthMm = paperWidthMm;
        d.paperHeightMm = paperHeightMm;
        d.titleSizeMm = titleSizeMm;
        d.textSizeMm = textSizeMm;
        d.qrSizeMm = qrSizeMm;
        d.contentOffsetYmm = contentOffsetYmm;
        d.titleBold = titleBold;
        d.textBold = textBold;
        d.titleAlign = titleAlign;
        for (String[] f : fields) {
            if (f != null) d.fields.add(new String[]{f.length > 0 ? f[0] : "", f.length > 1 ? f[1] : ""});
        }
        return d;
    }
}
