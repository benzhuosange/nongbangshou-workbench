package com.weida.rfidprint;

import java.util.ArrayList;
import java.util.List;

/** Data for exactly one label. */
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
}
