package org.eclipse.cmt.conan.editors;

import org.eclipse.cmt.conan.editors.syntax.ConanColorManager;
import org.eclipse.ui.editors.text.TextEditor;

public class ConanfileTxtEditor extends TextEditor {

    private final ConanColorManager colorManager = new ConanColorManager();

    public ConanfileTxtEditor() {
        setSourceViewerConfiguration(new ConanSourceViewerConfiguration(colorManager, false, this));
    }

    @Override
    public void dispose() {
        colorManager.dispose();
        super.dispose();
    }
}
