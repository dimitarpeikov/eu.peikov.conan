package org.eclipse.cmt.conan.editors;

import java.util.List;

import org.eclipse.cmt.conan.editors.assist.ConanDependencyVersionDialog;
import org.eclipse.cmt.conan.editors.quickfix.ConanQuickAssistProcessor;
import org.eclipse.cmt.conan.editors.syntax.ConanColorManager;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IMenuManager;
import org.eclipse.jface.action.Separator;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.ITextSelection;
import org.eclipse.jface.window.Window;
import org.eclipse.ui.editors.text.TextEditor;

public class ConanfilePyEditor extends TextEditor {

    private final ConanColorManager colorManager = new ConanColorManager();

    public ConanfilePyEditor() {
        setSourceViewerConfiguration(new ConanSourceViewerConfiguration(colorManager, true, this));
    }

    @Override
    protected void editorContextMenuAboutToShow(IMenuManager menu) {
        super.editorContextMenuAboutToShow(menu);
        menu.add(new Separator());
        menu.add(new Action("Select / Update Conan Dependency Version...") {
            @Override
            public void run() {
                openDependencyVersionSelector();
            }
        });
    }

    private void openDependencyVersionSelector() {
        IDocument doc = getDocumentProvider() != null ? getDocumentProvider().getDocument(getEditorInput()) : null;
        if (doc == null) {
            return;
        }
        int offset = 0;
        if (getSelectionProvider() != null && getSelectionProvider().getSelection() instanceof ITextSelection sel) {
            offset = sel.getOffset();
        }
        try {
            int lineIdx = doc.getLineOfOffset(offset);
            IRegion lineRegion = doc.getLineInformation(lineIdx);
            String lineText = doc.get(lineRegion.getOffset(), lineRegion.getLength());
            ConanQuickAssistProcessor.LineDependencySpan span =
                    ConanQuickAssistProcessor.findDependencyOnLine(lineText, lineRegion.getOffset(), true);

            String initPkg = span != null ? span.packageName() : "";
            String initSpec = span != null ? span.versionSpec() : "";
            ConanDependencyVersionDialog dlg = new ConanDependencyVersionDialog(
                    getSite().getShell(), initPkg, initSpec, List.of());
            if (dlg.open() == Window.OK && !dlg.getSelectedPackageName().isBlank() && !dlg.getSelectedVersionSpec().isBlank()) {
                String fullRef = dlg.getSelectedFullReference();
                if (span != null) {
                    doc.replace(span.refOffset(), span.refLength(), fullRef);
                } else {
                    String insert = "self.requires(\"" + fullRef + "\")";
                    doc.replace(offset, 0, insert);
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void dispose() {
        colorManager.dispose();
        super.dispose();
    }
}
