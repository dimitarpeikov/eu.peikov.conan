package org.eclipse.cmt.conan.editors.quickfix;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.eclipse.cmt.conan.editors.ConanEditorsPlugin;
import org.eclipse.core.resources.IMarker;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.jface.text.contentassist.IContextInformation;
import org.eclipse.jface.text.quickassist.IQuickAssistInvocationContext;
import org.eclipse.jface.text.quickassist.IQuickAssistProcessor;
import org.eclipse.jface.text.source.Annotation;
import org.eclipse.jface.text.source.IAnnotationModel;
import org.eclipse.jface.text.source.ISourceViewer;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.ui.texteditor.MarkerAnnotation;

/**
 * In-editor Quick Assist (Ctrl+1) processor offering instant Conan 2.x fixes on problem markers.
 */
public class ConanQuickAssistProcessor implements IQuickAssistProcessor {

    @Override
    public String getErrorMessage() {
        return null;
    }

    @Override
    public boolean canFix(Annotation annotation) {
        if (annotation instanceof MarkerAnnotation ma) {
            IMarker marker = ma.getMarker();
            return marker != null && marker.getAttribute(ConanEditorsPlugin.ATTR_FIX_ID, null) != null;
        }
        return false;
    }

    @Override
    public boolean canAssist(IQuickAssistInvocationContext invocationContext) {
        return true;
    }

    @Override
    public ICompletionProposal[] computeQuickAssistProposals(IQuickAssistInvocationContext context) {
        ISourceViewer viewer = context.getSourceViewer();
        if (viewer == null || viewer.getAnnotationModel() == null) {
            return new ICompletionProposal[0];
        }
        IAnnotationModel model = viewer.getAnnotationModel();
        IDocument doc = viewer.getDocument();
        int offset = context.getOffset();

        int currentLine;
        try {
            currentLine = doc.getLineOfOffset(offset) + 1;
        } catch (Exception e) {
            return new ICompletionProposal[0];
        }

        List<ICompletionProposal> proposals = new ArrayList<>();
        Iterator<Annotation> it = model.getAnnotationIterator();
        while (it.hasNext()) {
            Annotation ann = it.next();
            if (ann instanceof MarkerAnnotation ma) {
                IMarker marker = ma.getMarker();
                if (marker == null) {
                    continue;
                }
                int markerLine = marker.getAttribute(IMarker.LINE_NUMBER, -1);
                String fixId = marker.getAttribute(ConanEditorsPlugin.ATTR_FIX_ID, null);
                String replacement = marker.getAttribute(ConanEditorsPlugin.ATTR_REPLACEMENT, null);
                if (markerLine == currentLine && fixId != null && replacement != null) {
                    proposals.add(new LineReplacementProposal(
                            fixLabel(fixId, replacement),
                            currentLine,
                            ConanRecipeValidator.FIX_ADD_CMAKE_LAYOUT.equals(fixId),
                            replacement));
                }
            }
        }
        return proposals.toArray(ICompletionProposal[]::new);
    }

    public static String fixLabel(String fixId, String replacement) {
        return switch (fixId) {
            case ConanRecipeValidator.FIX_CONAN2_IMPORT -> "Migrate to Conan 2.x import ('from conan import ConanFile')";
            case ConanRecipeValidator.FIX_TOOL_REQUIRES_SECTION -> "Replace '[build_requires]' with '[tool_requires]'";
            case ConanRecipeValidator.FIX_CMAKE_GENERATORS -> "Migrate to Conan 2.x CMakeDeps & CMakeToolchain";
            case ConanRecipeValidator.FIX_ADD_CMAKE_LAYOUT -> "Add '[layout] cmake_layout' section";
            case ConanRecipeValidator.FIX_APPEND_VERSION -> "Append default version ('" + replacement + "')";
            default -> "Apply Conan quick fix";
        };
    }

    private static final class LineReplacementProposal implements ICompletionProposal {
        private final String label;
        private final int lineNumber;
        private final boolean appendAtEnd;
        private final String replacement;
        private int newCursorOffset;

        LineReplacementProposal(String label, int lineNumber, boolean appendAtEnd, String replacement) {
            this.label = label;
            this.lineNumber = lineNumber;
            this.appendAtEnd = appendAtEnd;
            this.replacement = replacement;
        }

        @Override
        public void apply(IDocument document) {
            try {
                if (appendAtEnd) {
                    int end = document.getLength();
                    document.replace(end, 0, replacement);
                    newCursorOffset = end + replacement.length();
                } else {
                    IRegion region = document.getLineInformation(lineNumber - 1);
                    document.replace(region.getOffset(), region.getLength(), replacement);
                    newCursorOffset = region.getOffset() + replacement.length();
                }
            } catch (Exception ignored) {
            }
        }

        @Override
        public Point getSelection(IDocument document) {
            return new Point(newCursorOffset, 0);
        }

        @Override
        public String getAdditionalProposalInfo() {
            return "Applies quick fix:\n" + replacement;
        }

        @Override
        public String getDisplayString() {
            return label;
        }

        @Override
        public Image getImage() {
            return null;
        }

        @Override
        public IContextInformation getContextInformation() {
            return null;
        }
    }
}
