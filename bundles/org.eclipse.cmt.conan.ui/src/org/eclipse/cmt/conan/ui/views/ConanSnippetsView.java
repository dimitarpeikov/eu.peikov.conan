package org.eclipse.cmt.conan.ui.views;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.eclipse.cmt.conan.core.extensions.ConanExtensionRegistry;
import org.eclipse.cmt.conan.core.extensions.ConanSnippet;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextSelection;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.part.ViewPart;
import org.eclipse.ui.texteditor.ITextEditor;

/**
 * Reusable Conan configuration snippets &amp; templates view with live preview,
 * one-click insertion into the active text editor, and clipboard copy.
 */
public class ConanSnippetsView extends ViewPart {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.snippets";

    private TreeViewer treeViewer;
    private Label descLabel;
    private Text previewText;
    private ConanSnippet selectedSnippet;

    @Override
    public void createPartControl(Composite parent) {
        SashForm sash = new SashForm(parent, SWT.HORIZONTAL);

        treeViewer = new TreeViewer(sash, SWT.SINGLE | SWT.BORDER | SWT.V_SCROLL);
        treeViewer.setContentProvider(new SnippetContentProvider());
        treeViewer.setLabelProvider(new LabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof Map.Entry<?, ?> entry) {
                    return String.valueOf(entry.getKey());
                }
                if (element instanceof ConanSnippet s) {
                    return s.title() + " (" + s.targetFileType() + ")";
                }
                return super.getText(element);
            }
        });

        Composite right = new Composite(sash, SWT.NONE);
        right.setLayout(new GridLayout(1, false));

        descLabel = new Label(right, SWT.WRAP);
        descLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        descLabel.setText("Select a Conan snippet to preview or double-click to insert into active editor.");

        previewText = new Text(right, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL);
        previewText.setFont(JFaceResources.getTextFont());
        previewText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        sash.setWeights(38, 62);

        treeViewer.addSelectionChangedListener(e -> {
            Object sel = treeViewer.getStructuredSelection().getFirstElement();
            if (sel instanceof ConanSnippet snippet) {
                selectedSnippet = snippet;
                descLabel.setText(snippet.description());
                previewText.setText(snippet.content());
            } else {
                selectedSnippet = null;
            }
        });

        treeViewer.addDoubleClickListener(e -> insertIntoActiveEditor());

        loadSnippets();
        contributeToolbar();
    }

    private void loadSnippets() {
        List<ConanSnippet> all = ConanExtensionRegistry.getAllSnippets();
        Map<String, List<ConanSnippet>> grouped = all.stream()
                .collect(Collectors.groupingBy(ConanSnippet::category, LinkedHashMap::new, Collectors.toList()));
        treeViewer.setInput(grouped);
        treeViewer.expandAll();
    }

    private void contributeToolbar() {
        IToolBarManager mgr = getViewSite().getActionBars().getToolBarManager();

        Action insertAction = new Action("Insert into Editor") {
            @Override
            public void run() {
                insertIntoActiveEditor();
            }
        };
        mgr.add(insertAction);

        Action copyAction = new Action("Copy to Clipboard") {
            @Override
            public void run() {
                if (selectedSnippet == null) {
                    return;
                }
                Clipboard cb = new Clipboard(getSite().getShell().getDisplay());
                try {
                    cb.setContents(new Object[] { selectedSnippet.content() },
                            new Transfer[] { TextTransfer.getInstance() });
                } finally {
                    cb.dispose();
                }
            }
        };
        mgr.add(copyAction);

        Action refreshAction = new Action("Refresh") {
            @Override
            public void run() {
                loadSnippets();
            }
        };
        mgr.add(refreshAction);
    }

    private void insertIntoActiveEditor() {
        if (selectedSnippet == null) {
            return;
        }
        IEditorPart editor = getSite().getPage().getActiveEditor();
        if (!(editor instanceof ITextEditor textEditor)) {
            MessageDialog.openInformation(getSite().getShell(), "Insert Snippet",
                    "Open a Conan recipe or profile in an editor to insert this snippet, or use 'Copy to Clipboard'.");
            return;
        }
        IDocument doc = textEditor.getDocumentProvider().getDocument(textEditor.getEditorInput());
        ISelection sel = textEditor.getSelectionProvider().getSelection();
        if (doc != null && sel instanceof ITextSelection textSel) {
            try {
                doc.replace(textSel.getOffset(), textSel.getLength(), selectedSnippet.content());
            } catch (Exception e) {
                MessageDialog.openError(getSite().getShell(), "Insert Failed", e.getMessage());
            }
        }
    }

    @Override
    public void setFocus() {
        if (treeViewer != null) {
            treeViewer.getControl().setFocus();
        }
    }

    private static final class SnippetContentProvider implements ITreeContentProvider {
        @Override
        public Object[] getElements(Object inputElement) {
            if (inputElement instanceof Map<?, ?> map) {
                return map.entrySet().toArray();
            }
            return new Object[0];
        }

        @Override
        public Object[] getChildren(Object parentElement) {
            if (parentElement instanceof Map.Entry<?, ?> entry && entry.getValue() instanceof List<?> list) {
                return list.toArray();
            }
            return new Object[0];
        }

        @Override
        public Object getParent(Object element) {
            return null;
        }

        @Override
        public boolean hasChildren(Object element) {
            return getChildren(element).length > 0;
        }
    }
}
