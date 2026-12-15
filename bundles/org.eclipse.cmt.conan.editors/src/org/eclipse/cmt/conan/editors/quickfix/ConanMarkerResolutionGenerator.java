package org.eclipse.cmt.conan.editors.quickfix;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.editors.ConanEditorsPlugin;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.ui.IMarkerResolution;
import org.eclipse.ui.IMarkerResolutionGenerator2;

/**
 * Problems View Quick Fix generator for Conan recipe markers.
 */
public class ConanMarkerResolutionGenerator implements IMarkerResolutionGenerator2 {

    @Override
    public boolean hasResolutions(IMarker marker) {
        return marker != null && marker.getAttribute(ConanEditorsPlugin.ATTR_FIX_ID, null) != null;
    }

    @Override
    public IMarkerResolution[] getResolutions(IMarker marker) {
        String fixId = marker.getAttribute(ConanEditorsPlugin.ATTR_FIX_ID, null);
        String replacement = marker.getAttribute(ConanEditorsPlugin.ATTR_REPLACEMENT, null);
        if (fixId == null || replacement == null) {
            return new IMarkerResolution[0];
        }
        return new IMarkerResolution[] {
                new IMarkerResolution() {
                    @Override
                    public String getLabel() {
                        return ConanQuickAssistProcessor.fixLabel(fixId, replacement);
                    }

                    @Override
                    public void run(IMarker m) {
                        if (!(m.getResource() instanceof IFile file) || !file.exists()) {
                            return;
                        }
                        try {
                            String content;
                            try (InputStream in = file.getContents()) {
                                content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            }
                            String updated;
                            if (ConanRecipeValidator.FIX_ADD_CMAKE_LAYOUT.equals(fixId)) {
                                updated = content + replacement;
                            } else {
                                int line = m.getAttribute(IMarker.LINE_NUMBER, 1) - 1;
                                String[] lines = content.split("\\R", -1);
                                if (line >= 0 && line < lines.length) {
                                    lines[line] = replacement;
                                }
                                updated = String.join("\n", lines);
                            }
                            file.setContents(new ByteArrayInputStream(updated.getBytes(StandardCharsets.UTF_8)),
                                    true, true, null);
                            m.delete();
                        } catch (Exception e) {
                            ConanCorePlugin.logError("Failed applying Conan marker quick fix", e);
                        }
                    }
                }
        };
    }
}
