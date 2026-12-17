package org.eclipse.cmt.conan.editors.quickfix;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.updates.ConanConflictDetector;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict.ConstraintSource;
import org.eclipse.cmt.conan.core.updates.ConanUpdateService;
import org.eclipse.cmt.conan.editors.ConanEditorsPlugin;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.reconciler.DirtyRegion;
import org.eclipse.jface.text.reconciler.IReconcilingStrategy;
import org.eclipse.jface.text.reconciler.IReconcilingStrategyExtension;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.texteditor.ITextEditor;

public class ConanReconcilingStrategy implements IReconcilingStrategy, IReconcilingStrategyExtension {

    private final ITextEditor editor;
    private IDocument document;

    public ConanReconcilingStrategy(ITextEditor editor) {
        this.editor = editor;
    }

    @Override
    public void setDocument(IDocument document) {
        this.document = document;
    }

    @Override
    public void reconcile(DirtyRegion dirtyRegion, IRegion subRegion) {
        validateDocument();
    }

    @Override
    public void reconcile(IRegion partition) {
        validateDocument();
    }

    @Override
    public void setProgressMonitor(IProgressMonitor monitor) {
    }

    @Override
    public void initialReconcile() {
        validateDocument();
    }

    private void validateDocument() {
        if (document == null || editor == null) {
            return;
        }
        IEditorInput input = editor.getEditorInput();
        if (!(input instanceof IFileEditorInput fileInput)) {
            return;
        }
        IFile file = fileInput.getFile();
        if (file == null || !file.exists()) {
            return;
        }
        String text = document.get();
        List<ConanRecipeValidator.ValidationIssue> issues = new ArrayList<>(
                ConanRecipeValidator.validate(file.getName(), text));
        appendLiveConflictIssues(file, text, issues);
        try {
            file.deleteMarkers(ConanEditorsPlugin.RECIPE_PROBLEM_MARKER, true, IResource.DEPTH_ZERO);
            for (ConanRecipeValidator.ValidationIssue issue : issues) {
                IMarker marker = file.createMarker(ConanEditorsPlugin.RECIPE_PROBLEM_MARKER);
                marker.setAttribute(IMarker.SEVERITY, issue.severity());
                marker.setAttribute(IMarker.LINE_NUMBER, issue.lineNumber());
                marker.setAttribute(IMarker.MESSAGE, issue.message());
                if (issue.fixId() != null) {
                    marker.setAttribute(ConanEditorsPlugin.ATTR_FIX_ID, issue.fixId());
                }
                if (issue.replacement() != null) {
                    marker.setAttribute(ConanEditorsPlugin.ATTR_REPLACEMENT, issue.replacement());
                }
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed updating Conan recipe validation markers", e);
        }
    }

    private static void appendLiveConflictIssues(
            IFile file,
            String text,
            List<ConanRecipeValidator.ValidationIssue> targetIssues) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getWorkspaceManager() == null) {
            return;
        }
        List<ConanProjectModel> models = core.getWorkspaceManager().getAllModels();
        if (models == null || models.isEmpty()) {
            return;
        }
        List<ConanDependencyConflict> conflicts = ConanConflictDetector.detectWorkspaceConflictsWithLiveBuffer(
                file, text, models, core.getPackageCatalogService());
        if (conflicts.isEmpty()) {
            return;
        }
        String[] lines = text.split("\\R", -1);
        for (ConanDependencyConflict conflict : conflicts) {
            int severity = conflict.kind() == ConanDependencyConflict.Kind.VERSION_CONFLICT
                    ? IMarker.SEVERITY_ERROR
                    : IMarker.SEVERITY_WARNING;
            for (ConstraintSource src : conflict.constraints()) {
                if (src.recipeFile() == null || !src.recipeFile().equals(file) || src.requirement() == null) {
                    continue;
                }
                int lineNum = Math.max(1, src.requirement().lineNumber());
                String fixId = null;
                String replacement = null;
                if (conflict.kind() == ConanDependencyConflict.Kind.VERSION_CONFLICT
                        && conflict.suggestedVersionSpec() != null
                        && !conflict.suggestedVersionSpec().isBlank()
                        && !conflict.suggestedVersionSpec().equals(src.versionSpec())) {
                    int idx = lineNum - 1;
                    if (idx >= 0 && idx < lines.length) {
                        String rewritten = ConanUpdateService.rewriteRecipeVersion(
                                text, src.requirement(), conflict.suggestedVersionSpec());
                        String[] rewrittenLines = rewritten.split("\\R", -1);
                        if (idx < rewrittenLines.length && !rewrittenLines[idx].equals(lines[idx])) {
                            fixId = ConanRecipeValidator.FIX_ALIGN_VERSION_CONFLICT;
                            replacement = rewrittenLines[idx];
                        }
                    }
                }
                targetIssues.add(new ConanRecipeValidator.ValidationIssue(
                        lineNum,
                        severity,
                        conflict.summary(),
                        fixId,
                        replacement));
            }
        }
    }
}
