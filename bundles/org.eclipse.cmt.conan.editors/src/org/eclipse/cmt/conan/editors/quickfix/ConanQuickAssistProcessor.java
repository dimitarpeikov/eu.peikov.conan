package org.eclipse.cmt.conan.editors.quickfix;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanVersionRange;
import org.eclipse.cmt.conan.core.updates.SemVer;
import org.eclipse.cmt.conan.editors.ConanEditorsPlugin;
import org.eclipse.cmt.conan.editors.assist.ConanDependencyVersionDialog;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.contentassist.CompletionProposal;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.jface.text.contentassist.IContextInformation;
import org.eclipse.jface.text.quickassist.IQuickAssistInvocationContext;
import org.eclipse.jface.text.quickassist.IQuickAssistProcessor;
import org.eclipse.jface.text.source.Annotation;
import org.eclipse.jface.text.source.IAnnotationModel;
import org.eclipse.jface.text.source.ISourceViewer;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.texteditor.MarkerAnnotation;

/**
 * In-editor Quick Assist (Ctrl+1) processor offering:
 * <ul>
 *   <li>Instant Conan 2.x quick fixes on validation problem markers</li>
 *   <li>Interactive package &amp; version range selection on {@code self.requires("pkg/...")} lines</li>
 *   <li>One-click updated-format proposals when newer in-range or outside-range versions exist</li>
 *   <li>Format conversions between exact ({@code fmt/11.0.2}), patch range ({@code fmt/11.0}),
 *       and bounded range ({@code fmt/[<12.0>=11.0]})</li>
 * </ul>
 */
public class ConanQuickAssistProcessor implements IQuickAssistProcessor {

    private static final Pattern PY_DEP_IN_QUOTES = Pattern.compile(
            "(?:self\\.(?:requires|tool_requires|test_requires)\\s*\\(|\\b(?:requires|tool_requires|test_requires)\\s*=\\s*[\\(\\[]?)\\s*[\"']([^\"'/\\s]+)/([^\"'\\s]+)[\"']");

    private static final Pattern TXT_DEP_LINE = Pattern.compile(
            "^\\s*([A-Za-z0-9_.-]+)/([^#\\s]+)");

    public record LineDependencySpan(int refOffset, int refLength, String packageName, String versionSpec) {
    }

    private final boolean pythonMode;

    public ConanQuickAssistProcessor() {
        this(true);
    }

    public ConanQuickAssistProcessor(boolean pythonMode) {
        this.pythonMode = pythonMode;
    }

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
        if (viewer == null) {
            return new ICompletionProposal[0];
        }
        IDocument doc = viewer.getDocument();
        int offset = context.getOffset();

        int currentLine;
        IRegion lineRegion;
        String lineText;
        try {
            currentLine = doc.getLineOfOffset(offset) + 1;
            lineRegion = doc.getLineInformation(currentLine - 1);
            lineText = doc.get(lineRegion.getOffset(), lineRegion.getLength());
        } catch (Exception e) {
            return new ICompletionProposal[0];
        }

        List<ICompletionProposal> proposals = new ArrayList<>();

        // 1. Marker-based quick fixes
        IAnnotationModel model = viewer.getAnnotationModel();
        if (model != null) {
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
        }

        // 2. Dependency version / range selection & update proposals on current line
        LineDependencySpan dep = findDependencyOnLine(lineText, lineRegion.getOffset(), pythonMode);
        if (dep != null) {
            addDependencyProposals(dep, proposals);
        }

        return proposals.toArray(ICompletionProposal[]::new);
    }

    public static LineDependencySpan findDependencyOnLine(String lineText, int lineStartOffset, boolean pythonMode) {
        if (lineText == null || lineText.isBlank()) {
            return null;
        }
        Pattern pattern = pythonMode ? PY_DEP_IN_QUOTES : TXT_DEP_LINE;
        Matcher m = pattern.matcher(lineText);
        if (m.find()) {
            int start = lineStartOffset + m.start(1);
            int end = lineStartOffset + m.end(2);
            return new LineDependencySpan(start, end - start, m.group(1).trim(), m.group(2).trim());
        }
        return null;
    }

    private void addDependencyProposals(LineDependencySpan dep, List<ICompletionProposal> proposals) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanPackageCatalogService catalog = core != null ? core.getPackageCatalogService() : null;
        List<String> versions = catalog != null
                ? catalog.getOrFetchPackageVersions(dep.packageName(), true, new NullProgressMonitor())
                : List.of();

        // Interactive dialog proposal
        proposals.add(new DependencyDialogQuickAssistProposal(dep, versions));

        Set<String> seenSpecs = new LinkedHashSet<>();
        seenSpecs.add(dep.versionSpec());

        ConanVersionRange current = ConanVersionRange.parse(dep.versionSpec());
        if (current.isValid()) {
            // Update proposals when newer versions exist in range or outside range
            if (!versions.isEmpty()) {
                ConanVersionRange.EvaluationResult eval = current.evaluate(versions, null);
                for (ConanVersionRange.VersionProposal p : eval.proposals()) {
                    if (seenSpecs.add(p.versionSpec())) {
                        String fullRef = dep.packageName() + "/" + p.versionSpec();
                        String prefix = p.inRangeUpdate() ? "[In-Range Update] " : "[New Release] ";
                        proposals.add(new CompletionProposal(
                                fullRef,
                                dep.refOffset(),
                                dep.refLength(),
                                fullRef.length(),
                                null,
                                prefix + "Change to " + dep.packageName() + "/" + p.label(),
                                null,
                                p.description()));
                    }
                }
            }

            // Format conversions for the current version even without catalog data
            SemVer base = current.getExactVersion() != null ? current.getExactVersion() : current.getLowerBound();
            if (base != null) {
                String patchShort = ConanVersionRange.formatPatchShort(base);
                if (seenSpecs.add(patchShort)) {
                    String fullRef = dep.packageName() + "/" + patchShort;
                    proposals.add(new CompletionProposal(
                            fullRef, dep.refOffset(), dep.refLength(), fullRef.length(),
                            null, "Convert to patch version range: " + fullRef, null,
                            "Uses patch version range syntax (" + patchShort + ".x)."));
                }
                String bounded = ConanVersionRange.formatMajorBoundedRange(base, true);
                if (seenSpecs.add(bounded)) {
                    String fullRef = dep.packageName() + "/" + bounded;
                    proposals.add(new CompletionProposal(
                            fullRef, dep.refOffset(), dep.refLength(), fullRef.length(),
                            null, "Convert to bounded version range: " + fullRef, null,
                            "Uses bounded Conan 2.x version range (" + bounded + ")."));
                }
            }
        }
    }

    public static String fixLabel(String fixId, String replacement) {
        return switch (fixId) {
            case ConanRecipeValidator.FIX_CONAN2_IMPORT -> "Migrate to Conan 2.x import ('from conan import ConanFile')";
            case ConanRecipeValidator.FIX_TOOL_REQUIRES_SECTION -> "Replace '[build_requires]' with '[tool_requires]'";
            case ConanRecipeValidator.FIX_CMAKE_GENERATORS -> "Migrate to Conan 2.x CMakeDeps & CMakeToolchain";
            case ConanRecipeValidator.FIX_ADD_CMAKE_LAYOUT -> "Add '[layout] cmake_layout' section";
            case ConanRecipeValidator.FIX_APPEND_VERSION -> "Append default version ('" + replacement + "')";
            case ConanRecipeValidator.FIX_ALIGN_VERSION_CONFLICT ->
                    "Align conflicting dependency version ('" + replacement.trim() + "')";
            default -> "Apply Conan quick fix";
        };
    }

    private static final class DependencyDialogQuickAssistProposal implements ICompletionProposal {
        private final LineDependencySpan dep;
        private final List<String> cachedVersions;
        private int newCursorOffset;

        DependencyDialogQuickAssistProposal(LineDependencySpan dep, List<String> cachedVersions) {
            this.dep = dep;
            this.cachedVersions = cachedVersions;
            this.newCursorOffset = dep.refOffset() + dep.refLength();
        }

        @Override
        public void apply(IDocument document) {
            Shell shell = Display.getCurrent() != null ? Display.getCurrent().getActiveShell() : null;
            ConanDependencyVersionDialog dlg = new ConanDependencyVersionDialog(
                    shell, dep.packageName(), dep.versionSpec(), cachedVersions);
            if (dlg.open() == Window.OK && !dlg.getSelectedPackageName().isBlank() && !dlg.getSelectedVersionSpec().isBlank()) {
                String replacement = dlg.getSelectedFullReference();
                try {
                    document.replace(dep.refOffset(), dep.refLength(), replacement);
                    newCursorOffset = dep.refOffset() + replacement.length();
                } catch (Exception ignored) {
                }
            }
        }

        @Override
        public Point getSelection(IDocument document) {
            return new Point(newCursorOffset, 0);
        }

        @Override
        public String getAdditionalProposalInfo() {
            ConanVersionRange parsed = ConanVersionRange.parse(dep.versionSpec());
            SemVer base = parsed.getExactVersion() != null
                    ? parsed.getExactVersion()
                    : (parsed.getLowerBound() != null ? parsed.getLowerBound() : new SemVer(1, 0, 0, "", "1.0.0"));
            String exact = base.getRaw();
            String patch = ConanVersionRange.formatPatchShort(base);
            String range = ConanVersionRange.formatMajorBoundedRange(base, true);
            return "Select exact version (" + dep.packageName() + "/" + exact + "), patch range ("
                    + dep.packageName() + "/" + patch + "), or bounded range (" + dep.packageName() + "/" + range + ").";
        }

        @Override
        public String getDisplayString() {
            return "Select / Update Conan version or range for '" + dep.packageName() + "'...";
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
