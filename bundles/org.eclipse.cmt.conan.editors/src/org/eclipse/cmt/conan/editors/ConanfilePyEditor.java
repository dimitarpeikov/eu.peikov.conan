package org.eclipse.cmt.conan.editors;

import org.eclipse.cmt.conan.editors.syntax.ConanColorManager;
import org.eclipse.ui.editors.text.TextEditor;

public class ConanfilePyEditor extends TextEditor {

    private final ConanColorManager colorManager = new ConanColorManager();

    public ConanfilePyEditor() {
        setSourceViewerConfiguration(new ConanSourceViewerConfiguration(colorManager, true, this));
    }

    @Override
    public void dispose() {
        colorManager.dispose();
        super.dispose();
    }
}
