package org.eclipse.cmt.conan.ui.preferences;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.core.preferences.ConanNewProjectDefaults;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

/**
 * Preference page allowing users to configure default key-value properties (such as
 * {@code license}, {@code author}, {@code version}, {@code url}, {@code homepage},
 * {@code description}, {@code topics}, or custom keys) automatically substituted into
 * newly created Conan project recipes and templates.
 */
public class ConanNewProjectDefaultsPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    public static final String PAGE_ID = "org.eclipse.cmt.conan.ui.preferences.newProjectDefaults";

    private static final class PropertyRow {
        String key;
        String value;

        PropertyRow(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }

    private TableViewer tableViewer;
    private Button editBtn;
    private Button removeBtn;
    private final List<PropertyRow> rows = new ArrayList<>();

    @Override
    public void init(IWorkbench workbench) {
        setDescription("Default key-value properties applied to conanfile.py and templates when creating new Conan C++ projects.");
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(2, false));

        tableViewer = new TableViewer(container, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        GridData tableGd = new GridData(SWT.FILL, SWT.FILL, true, true);
        tableGd.heightHint = 220;
        tableGd.widthHint = 480;
        table.setLayoutData(tableGd);

        TableViewerColumn keyCol = new TableViewerColumn(tableViewer, SWT.NONE);
        keyCol.getColumn().setText("Property (Key)");
        keyCol.getColumn().setWidth(150);
        keyCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof PropertyRow r ? r.key : "";
            }
        });

        TableViewerColumn valCol = new TableViewerColumn(tableViewer, SWT.NONE);
        valCol.getColumn().setText("Default Value");
        valCol.getColumn().setWidth(330);
        valCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof PropertyRow r ? r.value : "";
            }
        });

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());
        tableViewer.addSelectionChangedListener(_ -> updateButtonStates());
        tableViewer.addDoubleClickListener(_ -> editSelectedProperty());

        Composite btnCol = new Composite(container, SWT.NONE);
        btnCol.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        GridLayout bl = new GridLayout(1, false);
        bl.marginWidth = 0;
        bl.marginHeight = 0;
        btnCol.setLayout(bl);

        Button addBtn = new Button(btnCol, SWT.PUSH);
        addBtn.setText("Add...");
        addBtn.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> addProperty()));

        editBtn = new Button(btnCol, SWT.PUSH);
        editBtn.setText("Edit...");
        editBtn.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        editBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> editSelectedProperty()));

        removeBtn = new Button(btnCol, SWT.PUSH);
        removeBtn.setText("Remove");
        removeBtn.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        removeBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> removeSelectedProperties()));

        Button stdBtn = new Button(btnCol, SWT.PUSH);
        stdBtn.setText("Add Standard Keys");
        stdBtn.setToolTipText("Add missing standard Conan recipe keys (version, license, author, url, homepage, description, topics)");
        stdBtn.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        stdBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> addStandardKeys()));

        Label hint = new Label(container, SWT.WRAP);
        GridData hintGd = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        hintGd.widthHint = 560;
        hint.setLayoutData(hintGd);
        hint.setText(
                "Non-empty properties are automatically substituted into conanfile.py attributes "
                        + "(e.g. license = \"MIT\", author = \"...\", version = \"0.1.0\", url = \"...\"), "
                        + "inserted if missing, replaced for ${key} / {{ key }} placeholders, and passed via -d to custom templates.\n"
                        + "Placeholders supported in values: ${name} (package name), ${projectName} (Eclipse project name). "
                        + "Comma-separated 'topics' values are formatted as a Python tuple.");

        loadRowsFromMap(ConanNewProjectDefaults.load());
        updateButtonStates();
        return container;
    }

    private void loadRowsFromMap(Map<String, String> map) {
        rows.clear();
        if (map != null) {
            for (Map.Entry<String, String> e : map.entrySet()) {
                rows.add(new PropertyRow(e.getKey(), e.getValue() != null ? e.getValue() : ""));
            }
        }
        tableViewer.setInput(rows);
        tableViewer.refresh();
    }

    private void updateButtonStates() {
        IStructuredSelection sel = tableViewer.getStructuredSelection();
        boolean hasSel = !sel.isEmpty();
        if (editBtn != null && !editBtn.isDisposed()) {
            editBtn.setEnabled(sel.size() == 1);
        }
        if (removeBtn != null && !removeBtn.isDisposed()) {
            removeBtn.setEnabled(hasSel);
        }
    }

    private void addProperty() {
        PropertyEditDialog dlg = new PropertyEditDialog(getShell(), "Add New Project Property", "", "", false);
        if (dlg.open() == Window.OK) {
            String key = dlg.getKey();
            String val = dlg.getValue();
            for (PropertyRow r : rows) {
                if (r.key.equals(key)) {
                    r.value = val;
                    tableViewer.refresh();
                    return;
                }
            }
            rows.add(new PropertyRow(key, val));
            tableViewer.refresh();
        }
    }

    private void editSelectedProperty() {
        Object sel = tableViewer.getStructuredSelection().getFirstElement();
        if (!(sel instanceof PropertyRow row)) {
            return;
        }
        PropertyEditDialog dlg = new PropertyEditDialog(getShell(), "Edit New Project Property", row.key, row.value, true);
        if (dlg.open() == Window.OK) {
            String newKey = dlg.getKey();
            String newVal = dlg.getValue();
            if (!newKey.equals(row.key)) {
                rows.removeIf(r -> r != row && r.key.equals(newKey));
            }
            row.key = newKey;
            row.value = newVal;
            tableViewer.refresh();
        }
    }

    private void removeSelectedProperties() {
        IStructuredSelection sel = tableViewer.getStructuredSelection();
        if (sel.isEmpty()) {
            return;
        }
        for (Object o : sel.toList()) {
            if (o instanceof PropertyRow r) {
                rows.remove(r);
            }
        }
        tableViewer.refresh();
        updateButtonStates();
    }

    private void addStandardKeys() {
        for (String stdKey : ConanNewProjectDefaults.standardKeys()) {
            boolean exists = rows.stream().anyMatch(r -> r.key.equals(stdKey));
            if (!exists) {
                String defVal = "version".equals(stdKey) ? ConanNewProjectDefaults.DEFAULT_VERSION : "";
                rows.add(new PropertyRow(stdKey, defVal));
            }
        }
        tableViewer.refresh();
    }

    @Override
    protected void performDefaults() {
        loadRowsFromMap(ConanNewProjectDefaults.builtInDefaults());
        updateButtonStates();
        super.performDefaults();
    }

    @Override
    public boolean performOk() {
        Map<String, String> map = new LinkedHashMap<>();
        for (PropertyRow r : rows) {
            String k = r.key == null ? "" : r.key.trim();
            if (!k.isEmpty()) {
                map.put(k, r.value == null ? "" : r.value);
            }
        }
        ConanNewProjectDefaults.save(map);
        return true;
    }

    private static final class PropertyEditDialog extends Dialog {

        private final String dialogTitle;
        private final String initialKey;
        private final String initialValue;
        private final boolean editing;

        private Combo keyCombo;
        private Text valueText;
        private String resultKey = "";
        private String resultValue = "";

        PropertyEditDialog(Shell parentShell, String title, String initialKey, String initialValue, boolean editing) {
            super(parentShell);
            this.dialogTitle = title;
            this.initialKey = initialKey != null ? initialKey : "";
            this.initialValue = initialValue != null ? initialValue : "";
            this.editing = editing;
        }

        @Override
        protected void configureShell(Shell newShell) {
            super.configureShell(newShell);
            newShell.setText(dialogTitle);
        }

        @Override
        protected Control createDialogArea(Composite parent) {
            Composite area = (Composite) super.createDialogArea(parent);
            Composite comp = new Composite(area, SWT.NONE);
            comp.setLayout(new GridLayout(2, false));
            GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
            gd.widthHint = 440;
            comp.setLayoutData(gd);

            new Label(comp, SWT.NONE).setText("Property Key:");
            keyCombo = new Combo(comp, SWT.DROP_DOWN);
            keyCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            for (String k : ConanNewProjectDefaults.standardKeys()) {
                keyCombo.add(k);
            }
            keyCombo.setText(initialKey);
            keyCombo.addModifyListener(_ -> validate());

            new Label(comp, SWT.NONE).setText("Default Value:");
            valueText = new Text(comp, SWT.BORDER);
            valueText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            valueText.setText(initialValue);
            valueText.setMessage("e.g. MIT, Name <email>, https://github.com/org/${name}");

            if (editing) {
                valueText.setFocus();
                valueText.selectAll();
            } else {
                keyCombo.setFocus();
            }
            return area;
        }

        @Override
        protected void createButtonsForButtonBar(Composite parent) {
            super.createButtonsForButtonBar(parent);
            validate();
        }

        private void validate() {
            Button ok = getButton(IDialogConstants.OK_ID);
            if (ok != null && !ok.isDisposed()) {
                ok.setEnabled(!keyCombo.getText().trim().isEmpty());
            }
        }

        @Override
        protected void okPressed() {
            resultKey = keyCombo.getText().trim();
            resultValue = valueText.getText();
            super.okPressed();
        }

        String getKey() {
            return resultKey;
        }

        String getValue() {
            return resultValue;
        }
    }
}
