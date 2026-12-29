package com.weida.rfidprint;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Code-only, ScrollView-based template editor sized for narrow Android handhelds. */
public class LabelTemplateActivity extends Activity {
    private static final int INK = 0xFF17233D;
    private static final int MUTED = 0xFF64748B;
    private static final int BLUE = 0xFF2563EB;

    private LinearLayout templateList;
    private LinearLayout editorBox;
    private TextView currentStatus;
    private TextView sourceStatus;
    private LabelPreviewView preview;
    private LabelTemplate editing;
    private LabelData previewRaw;
    private boolean binding;
    private boolean realData;

    private EditText nameInput;
    private EditText paperWidthInput;
    private EditText paperHeightInput;
    private EditText titleInput;
    private EditText qrInput;
    private EditText titleSizeInput;
    private EditText textSizeInput;
    private EditText qrSizeInput;
    private EditText offsetInput;
    private CheckBox showQrInput;
    private CheckBox showTimeInput;
    private CheckBox showEpcInput;
    private CheckBox titleBoldInput;
    private CheckBox textBoldInput;
    private Spinner qrAfterRowInput;
    private Spinner titleAlignInput;
    private final EditText[] rowLabels = new EditText[LabelTemplate.MAX_ROWS];
    private final EditText[] rowValues = new EditText[LabelTemplate.MAX_ROWS];

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PrintService.ensureStarted(getApplicationContext());
        editing = LabelTemplateStore.selected(this);
        acquirePreviewData();
        buildScreen();
        reloadTemplateList();
        rebuildEditor();
        updatePreview();
    }

    @Override protected void onResume() {
        super.onResume();
        if (preview != null) {
            acquirePreviewData();
            updatePreview();
        }
    }

    private void buildScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(24));
        root.setBackgroundColor(0xFFF1F5F9);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout header = horizontal();
        TextView heading = text("标签模板", 24, INK, true);
        header.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button back = button("返回");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        backParams.leftMargin = dp(8);
        header.addView(back, backParams);
        root.addView(header, matchWrap());

        TextView intro = text("修改后保存即可用于打印。纸张、字号和偏移均以毫米计。", 13, MUTED, false);
        intro.setPadding(0, dp(4), 0, dp(12));
        root.addView(intro, matchWrap());

        LinearLayout listCard = card();
        listCard.addView(section("模板列表"), matchWrap());
        templateList = new LinearLayout(this);
        templateList.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(templateList, matchWrap());
        Button create = button("新建模板（以通用版式为基础）");
        create.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { createTemplate(); }
        });
        listCard.addView(create, matchWrap());
        addCard(root, listCard);

        LinearLayout previewCard = card();
        previewCard.addView(section("实时预览"), matchWrap());
        sourceStatus = text("", 12, MUTED, false);
        sourceStatus.setPadding(0, 0, 0, dp(8));
        previewCard.addView(sourceStatus, matchWrap());
        preview = new LabelPreviewView(this);
        previewCard.addView(preview, matchWrap());
        addCard(root, previewCard);

        LinearLayout editorCard = card();
        editorCard.addView(section("模板设置"), matchWrap());
        currentStatus = text("", 13, BLUE, true);
        currentStatus.setPadding(0, 0, 0, dp(8));
        editorCard.addView(currentStatus, matchWrap());
        editorBox = new LinearLayout(this);
        editorBox.setOrientation(LinearLayout.VERTICAL);
        editorCard.addView(editorBox, matchWrap());
        addCard(root, editorCard);

        setContentView(scroll);
    }

    private void reloadTemplateList() {
        if (templateList == null) return;
        templateList.removeAllViews();
        List<LabelTemplate> templates = LabelTemplateStore.list(this);
        String selectedId = LabelTemplateStore.getSelectedId(this);
        for (final LabelTemplate item : templates) {
            LinearLayout itemCard = smallCard();
            String type = LabelTemplateStore.isBuiltIn(item.id) ? "内置" : "用户";
            String selected = item.id.equals(selectedId) ? " · 当前使用" : "";
            itemCard.addView(text(item.name + "（" + type + selected + "）", 16, INK, true), matchWrap());
            itemCard.addView(text(numberText(item.paperWidthMm, 40) + " × "
                    + numberText(item.paperHeightMm, 60) + " mm", 12, MUTED, false), matchWrap());

            Button use = button("使用并编辑");
            use.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    LabelTemplateStore.setSelectedId(LabelTemplateActivity.this, item.id);
                    PrintService.notifyConfigChanged(getApplicationContext());
                    loadTemplate(item.id);
                }
            });
            itemCard.addView(use, matchWrap());

            LinearLayout actions = horizontal();
            Button duplicate = button("复制");
            duplicate.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { duplicateTemplate(item.id); }
            });
            Button delete = button("删除");
            delete.setEnabled(!LabelTemplateStore.isBuiltIn(item.id));
            delete.setAlpha(delete.isEnabled() ? 1.0f : 0.4f);
            delete.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDelete(item); }
            });
            actions.addView(duplicate, weightedButton(true));
            actions.addView(delete, weightedButton(false));
            itemCard.addView(actions, matchWrap());
            templateList.addView(itemCard);
        }
    }

    private void rebuildEditor() {
        if (editing == null) editing = LabelTemplateStore.selected(this);
        editing = editing.copy();
        while (editing.rows.size() < LabelTemplate.MAX_ROWS) editing.rows.add(new LabelTemplate.Row("", ""));
        while (editing.rows.size() > LabelTemplate.MAX_ROWS) editing.rows.remove(editing.rows.size() - 1);
        binding = true;
        editorBox.removeAllViews();
        currentStatus.setText("正在编辑：" + safe(editing.name));

        nameInput = textInput(safe(editing.name), "例如：红脏 40×60");
        addLabeled(editorBox, "模板名称", nameInput);

        paperWidthInput = numberInput(numberText(editing.paperWidthMm, 40), false);
        paperHeightInput = numberInput(numberText(editing.paperHeightMm, 60), false);
        addPair(editorBox, "纸张宽度 (mm)", paperWidthInput, "纸张高度 (mm)", paperHeightInput);

        titleInput = textInput(safe(editing.title), "{标签类型}标签 或固定标题");
        addLabeled(editorBox, "标题 / 标题变量", titleInput);
        TextView variables = text("可用变量：{标签类型} {打印时间} {客户名} {耳标号} {电话号码} {qr} {epc}",
                12, MUTED, false);
        variables.setPadding(0, dp(2), 0, dp(10));
        editorBox.addView(variables, matchWrap());

        for (int i = 0; i < LabelTemplate.MAX_ROWS; i++) {
            LinearLayout rowCard = smallCard();
            rowCard.addView(text("内容第 " + (i + 1) + " 行（值为空则打印时跳过）", 13, INK, true), matchWrap());
            rowLabels[i] = textInput(safe(editing.rows.get(i).label), "行标题，例如 客户名");
            rowValues[i] = textInput(safe(editing.rows.get(i).value), "固定值或 {客户名}");
            addLabeled(rowCard, "行标题", rowLabels[i]);
            addLabeled(rowCard, "行内容 / 变量", rowValues[i]);
            editorBox.addView(rowCard);
        }

        qrInput = textInput(safe(editing.qr), "{qr}、{epc} 或固定二维码内容");
        addLabeled(editorBox, "二维码内容 / 变量", qrInput);
        showQrInput = check("显示二维码", editing.showQr);
        editorBox.addView(showQrInput, matchWrap());
        qrAfterRowInput = spinner(new String[]{"第 1 行前", "第 1 行后", "第 2 行后", "第 3 行后", "第 4 行后"});
        qrAfterRowInput.setSelection(Math.max(0, Math.min(LabelTemplate.MAX_ROWS, editing.qrAfterRow)));
        addLabeled(editorBox, "二维码位置", qrAfterRowInput);

        titleSizeInput = numberInput(numberText(editing.titleSizeMm, 3.4), false);
        textSizeInput = numberInput(numberText(editing.textSizeMm, 2.4), false);
        addPair(editorBox, "标题字号 (mm)", titleSizeInput, "正文字号 (mm)", textSizeInput);
        qrSizeInput = numberInput(numberText(editing.qrSizeMm, 18), false);
        offsetInput = numberInput(numberText(editing.contentOffsetYmm, 0), true);
        addPair(editorBox, "QR 尺寸 (mm)", qrSizeInput, "内容 Y 偏移 (mm)", offsetInput);

        titleBoldInput = check("标题粗体", editing.titleBold);
        textBoldInput = check("正文粗体", editing.textBold);
        editorBox.addView(titleBoldInput, matchWrap());
        editorBox.addView(textBoldInput, matchWrap());
        titleAlignInput = spinner(new String[]{"左对齐", "居中", "右对齐"});
        titleAlignInput.setSelection(Math.max(0, Math.min(2, editing.titleAlign)));
        addLabeled(editorBox, "标题对齐", titleAlignInput);

        showTimeInput = check("页脚显示打印时间", editing.showTime);
        showEpcInput = check("页脚显示 EPC", editing.showEpc);
        editorBox.addView(showTimeInput, matchWrap());
        editorBox.addView(showEpcInput, matchWrap());

        LinearLayout buttons = horizontal();
        Button save = button("保存模板");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveTemplate(); }
        });
        Button test = button("测试预览");
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testPreview(); }
        });
        buttons.addView(save, weightedButton(true));
        buttons.addView(test, weightedButton(false));
        editorBox.addView(buttons, matchWrap());

        Button defaults = button("恢复此模板的默认版式");
        defaults.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { restoreDefaults(); }
        });
        editorBox.addView(defaults, matchWrap());
        TextView note = text("保存后会选中此模板并通知打印服务。内置模板只能修改，不能删除。", 12, MUTED, false);
        note.setPadding(0, dp(6), 0, 0);
        editorBox.addView(note, matchWrap());

        watch(nameInput);
        watch(paperWidthInput);
        watch(paperHeightInput);
        watch(titleInput);
        watch(qrInput);
        watch(titleSizeInput);
        watch(textSizeInput);
        watch(qrSizeInput);
        watch(offsetInput);
        for (int i = 0; i < LabelTemplate.MAX_ROWS; i++) {
            watch(rowLabels[i]);
            watch(rowValues[i]);
        }
        listen(showQrInput);
        listen(showTimeInput);
        listen(showEpcInput);
        listen(titleBoldInput);
        listen(textBoldInput);
        listen(qrAfterRowInput);
        listen(titleAlignInput);
        binding = false;
    }

    private void saveTemplate() {
        LabelTemplate candidate = readEditor(true);
        if (candidate == null) return;
        if (!LabelTemplateStore.save(this, candidate)) {
            Toast.makeText(this, "保存失败，请检查名称、数值及存储空间", Toast.LENGTH_LONG).show();
            return;
        }
        editing = candidate;
        LabelTemplateStore.setSelectedId(this, candidate.id);
        PrintService.notifyConfigChanged(getApplicationContext());
        currentStatus.setText("正在编辑：" + safe(candidate.name));
        reloadTemplateList();
        updatePreview();
        Toast.makeText(this, "模板已保存并设为当前使用", Toast.LENGTH_SHORT).show();
    }

    private void testPreview() {
        final LabelTemplate candidate = readEditor(true);
        if (candidate == null) return;
        updatePreview();
        FrameLayout container = new FrameLayout(this);
        container.setPadding(dp(4), dp(4), dp(4), dp(4));
        LabelPreviewView large = new LabelPreviewView(this);
        container.addView(large, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(330)));
        large.setTemplate(candidate, previewRaw);
        new AlertDialog.Builder(this)
                .setTitle(realData ? "测试预览 · 真实数据" : "测试预览 · 示例数据")
                .setView(container)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void restoreDefaults() {
        if (editing == null) return;
        String id = editing.id;
        String oldName = editing.name;
        LabelTemplate base;
        if (LabelTemplateStore.BUILTIN_RED.equals(id)) base = LabelTemplate.redTemplate();
        else if (LabelTemplateStore.BUILTIN_WHITE.equals(id)) base = LabelTemplate.whiteTemplate();
        else base = LabelTemplate.defaults();
        base.id = id;
        base.name = LabelTemplateStore.isBuiltIn(id) ? base.name : oldName;
        editing = base;
        rebuildEditor();
        updatePreview();
        Toast.makeText(this, "已恢复默认版式，点击“保存模板”后生效", Toast.LENGTH_LONG).show();
    }

    private void createTemplate() {
        LabelTemplate created = LabelTemplateStore.duplicate(this,
                LabelTemplateStore.BUILTIN_GENERAL, "新建模板");
        if (created == null) {
            Toast.makeText(this, "新建失败", Toast.LENGTH_SHORT).show();
            return;
        }
        LabelTemplateStore.setSelectedId(this, created.id);
        PrintService.notifyConfigChanged(getApplicationContext());
        loadTemplate(created.id);
        Toast.makeText(this, "已新建用户模板", Toast.LENGTH_SHORT).show();
    }

    private void duplicateTemplate(String id) {
        LabelTemplate source = LabelTemplateStore.get(this, id);
        LabelTemplate created = LabelTemplateStore.duplicate(this, id, source.name + " 副本");
        if (created == null) {
            Toast.makeText(this, "复制失败", Toast.LENGTH_SHORT).show();
            return;
        }
        LabelTemplateStore.setSelectedId(this, created.id);
        PrintService.notifyConfigChanged(getApplicationContext());
        loadTemplate(created.id);
        Toast.makeText(this, "已复制并选中新模板", Toast.LENGTH_SHORT).show();
    }

    private void confirmDelete(final LabelTemplate item) {
        if (LabelTemplateStore.isBuiltIn(item.id)) return;
        new AlertDialog.Builder(this)
                .setTitle("删除模板")
                .setMessage("确定删除“" + item.name + "”？此操作不可撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (!LabelTemplateStore.delete(LabelTemplateActivity.this, item.id)) {
                            Toast.makeText(LabelTemplateActivity.this, "删除失败", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        PrintService.notifyConfigChanged(getApplicationContext());
                        loadTemplate(LabelTemplateStore.getSelectedId(LabelTemplateActivity.this));
                        Toast.makeText(LabelTemplateActivity.this, "模板已删除", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private void loadTemplate(String id) {
        editing = LabelTemplateStore.get(this, id);
        reloadTemplateList();
        rebuildEditor();
        updatePreview();
    }

    private LabelTemplate readEditor(boolean showErrors) {
        if (editing == null || nameInput == null) return null;
        LabelTemplate candidate = editing.copy();
        candidate.name = value(nameInput);
        if (candidate.name.length() == 0) {
            if (showErrors) error(nameInput, "请输入模板名称");
            return null;
        }
        if (candidate.name.length() > 80) {
            if (showErrors) error(nameInput, "模板名称不能超过 80 个字符");
            return null;
        }
        Double paperWidth = number(paperWidthInput, "纸张宽度", 10, 120, showErrors);
        Double paperHeight = number(paperHeightInput, "纸张高度", 10, 300, showErrors);
        Double titleSize = number(titleSizeInput, "标题字号", 1, 12, showErrors);
        Double textSize = number(textSizeInput, "正文字号", 1, 12, showErrors);
        Double qrSize = number(qrSizeInput, "QR 尺寸", 5, 60, showErrors);
        Double offset = number(offsetInput, "内容 Y 偏移", -8, 30, showErrors);
        if (paperWidth == null || paperHeight == null || titleSize == null || textSize == null
                || qrSize == null || offset == null) return null;

        candidate.paperWidthMm = paperWidth;
        candidate.paperHeightMm = paperHeight;
        candidate.titleSizeMm = titleSize;
        candidate.textSizeMm = textSize;
        candidate.qrSizeMm = qrSize;
        candidate.contentOffsetYmm = offset;
        candidate.title = value(titleInput);
        candidate.qr = value(qrInput);
        candidate.showQr = showQrInput.isChecked();
        candidate.showTime = showTimeInput.isChecked();
        candidate.showEpc = showEpcInput.isChecked();
        candidate.titleBold = titleBoldInput.isChecked();
        candidate.textBold = textBoldInput.isChecked();
        candidate.qrAfterRow = qrAfterRowInput.getSelectedItemPosition();
        candidate.titleAlign = titleAlignInput.getSelectedItemPosition();
        candidate.rows.clear();
        for (int i = 0; i < LabelTemplate.MAX_ROWS; i++) {
            candidate.rows.add(new LabelTemplate.Row(value(rowLabels[i]), value(rowValues[i])));
        }
        return candidate;
    }

    private void updatePreviewFromEditor() {
        if (binding || preview == null) return;
        LabelTemplate candidate = readEditor(false);
        if (candidate != null) preview.setTemplate(candidate, previewRaw);
    }

    private void updatePreview() {
        if (preview == null || editing == null) return;
        LabelTemplate candidate = readEditor(false);
        preview.setTemplate(candidate == null ? editing : candidate, previewRaw);
        updateDataStatus();
    }

    private void acquirePreviewData() {
        try {
            LabelData latest = PrintService.getRawLabelForEditing();
            if (latest != null) {
                previewRaw = latest.copy();
                realData = true;
                updateDataStatus();
                return;
            }
        } catch (Throwable ignore) { }
        previewRaw = sampleData();
        realData = false;
        updateDataStatus();
    }

    private void updateDataStatus() {
        if (sourceStatus != null) {
            sourceStatus.setText(realData ? "数据源：打印服务中的最近真实标签"
                    : "数据源：示例标签（尚无最近真实标签）");
        }
    }

    private LabelData sampleData() {
        LabelData sample = new LabelData();
        sample.epc = "6180000000012346";
        sample.title = "红脏标签";
        sample.qr = "NBS-DEMO-6180000000012346";
        sample.printTime = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        sample.serialNo = 1;
        sample.showQr = true;
        sample.showTime = true;
        sample.showEpc = true;
        sample.qrAfterRow = 2;
        sample.fields.add(new String[]{"标签类型", "红脏"});
        sample.fields.add(new String[]{"客户名", "示例客户"});
        sample.fields.add(new String[]{"耳标号", "6180000000012346"});
        sample.fields.add(new String[]{"电话号码", "13800000000"});
        return sample;
    }

    private Double number(EditText input, String label, double min, double max, boolean showErrors) {
        try {
            String value = value(input);
            if (value.length() == 0) throw new NumberFormatException("empty");
            double result = Double.parseDouble(value);
            if (Double.isNaN(result) || Double.isInfinite(result) || result < min || result > max) {
                throw new NumberFormatException("range");
            }
            return result;
        } catch (Throwable error) {
            if (showErrors) error(input, label + "需在 " + numberText(min, 0) + "～" + numberText(max, 0) + " 之间");
            return null;
        }
    }

    private void error(EditText input, String message) {
        input.setError(message);
        input.requestFocus();
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void watch(EditText input) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { updatePreviewFromEditor(); }
        });
    }

    private void listen(CheckBox input) {
        input.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                updatePreviewFromEditor();
            }
        });
    }

    private void listen(Spinner input) {
        input.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updatePreviewFromEditor();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    private LinearLayout card() {
        LinearLayout layout = vertical();
        layout.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(12));
        layout.setBackground(background);
        return layout;
    }

    private LinearLayout smallCard() {
        LinearLayout layout = vertical();
        layout.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFFF8FAFC);
        background.setCornerRadius(dp(8));
        background.setStroke(dp(1), 0xFFE2E8F0);
        layout.setBackground(background);
        LinearLayout.LayoutParams params = matchWrap();
        params.bottomMargin = dp(8);
        layout.setLayoutParams(params);
        return layout;
    }

    private void addCard(LinearLayout root, View card) {
        LinearLayout.LayoutParams params = matchWrap();
        params.bottomMargin = dp(10);
        root.addView(card, params);
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView section(String value) {
        TextView view = text(value, 18, INK, true);
        view.setPadding(0, 0, 0, dp(10));
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return view;
    }

    private Button button(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        return button;
    }

    private EditText textInput(String value, String hint) {
        EditText input = new EditText(this);
        input.setTextSize(15);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setSingleLine(true);
        input.setText(value);
        input.setHint(hint);
        return input;
    }

    private EditText numberInput(String value, boolean signed) {
        EditText input = textInput(value, "0");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | (signed ? InputType.TYPE_NUMBER_FLAG_SIGNED : 0));
        input.setSelectAllOnFocus(true);
        return input;
    }

    private CheckBox check(String value, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(value);
        box.setTextSize(15);
        box.setTextColor(INK);
        box.setChecked(checked);
        box.setMinHeight(dp(48));
        return box;
    }

    private Spinner spinner(String[] values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    private void addLabeled(LinearLayout parent, String label, View input) {
        LinearLayout box = fieldBox(label, input);
        parent.addView(box, matchWrap());
    }

    private void addPair(LinearLayout parent, String leftLabel, EditText left,
                         String rightLabel, EditText right) {
        LinearLayout row = horizontal();
        LinearLayout leftBox = fieldBox(leftLabel, left);
        LinearLayout rightBox = fieldBox(rightLabel, right);
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        leftParams.rightMargin = dp(4);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        rightParams.leftMargin = dp(4);
        row.addView(leftBox, leftParams);
        row.addView(rightBox, rightParams);
        parent.addView(row, matchWrap());
    }

    private LinearLayout fieldBox(String label, View input) {
        LinearLayout box = vertical();
        TextView caption = text(label, 12, MUTED, false);
        caption.setPadding(0, dp(6), 0, 0);
        box.addView(caption, matchWrap());
        box.addView(input, matchWrap());
        return box;
    }

    private LinearLayout.LayoutParams weightedButton(boolean left) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (left) params.rightMargin = dp(4);
        else params.leftMargin = dp(4);
        return params;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static String value(EditText input) {
        return input == null || input.getText() == null ? "" : input.getText().toString().trim();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String numberText(double value, double fallback) {
        if (Double.isNaN(value) || Double.isInfinite(value)) value = fallback;
        if (value == 0 && fallback != 0) value = fallback;
        DecimalFormat format = new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(Locale.US));
        return format.format(value);
    }

    private int dp(int value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }
}
