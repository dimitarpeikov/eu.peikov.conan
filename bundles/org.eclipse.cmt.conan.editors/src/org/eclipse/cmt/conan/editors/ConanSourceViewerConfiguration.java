package org.eclipse.cmt.conan.editors;

import org.eclipse.cmt.conan.editors.assist.ConanContentAssistProcessor;
import org.eclipse.cmt.conan.editors.quickfix.ConanQuickAssistProcessor;
import org.eclipse.cmt.conan.editors.quickfix.ConanReconcilingStrategy;
import org.eclipse.cmt.conan.editors.syntax.ConanColorManager;
import org.eclipse.cmt.conan.editors.syntax.ConanfilePyScanner;
import org.eclipse.cmt.conan.editors.syntax.ConanfileTxtScanner;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.contentassist.ContentAssistant;
import org.eclipse.jface.text.contentassist.IContentAssistant;
import org.eclipse.jface.text.presentation.IPresentationReconciler;
import org.eclipse.jface.text.presentation.PresentationReconciler;
import org.eclipse.jface.text.quickassist.IQuickAssistAssistant;
import org.eclipse.jface.text.quickassist.QuickAssistAssistant;
import org.eclipse.jface.text.reconciler.IReconciler;
import org.eclipse.jface.text.reconciler.MonoReconciler;
import org.eclipse.jface.text.rules.DefaultDamagerRepairer;
import org.eclipse.jface.text.rules.ITokenScanner;
import org.eclipse.jface.text.source.ISourceViewer;
import org.eclipse.ui.editors.text.TextSourceViewerConfiguration;
import org.eclipse.ui.texteditor.ITextEditor;

public class ConanSourceViewerConfiguration extends TextSourceViewerConfiguration {

    private final ConanColorManager colorManager;
    private final boolean pythonMode;
    private final ITextEditor editor;

    public ConanSourceViewerConfiguration(ConanColorManager colorManager, boolean pythonMode, ITextEditor editor) {
        this.colorManager = colorManager;
        this.pythonMode = pythonMode;
        this.editor = editor;
    }

    @Override
    public IPresentationReconciler getPresentationReconciler(ISourceViewer sourceViewer) {
        PresentationReconciler reconciler = new PresentationReconciler();
        boolean darkTheme = ConanColorManager.isDarkTheme(sourceViewer != null ? sourceViewer.getTextWidget() : null);
        ITokenScanner scanner = pythonMode
                ? new ConanfilePyScanner(colorManager, darkTheme)
                : new ConanfileTxtScanner(colorManager, darkTheme);
        DefaultDamagerRepairer dr = new DefaultDamagerRepairer(scanner);
        reconciler.setDamager(dr, IDocument.DEFAULT_CONTENT_TYPE);
        reconciler.setRepairer(dr, IDocument.DEFAULT_CONTENT_TYPE);
        return reconciler;
    }

    @Override
    public IContentAssistant getContentAssistant(ISourceViewer sourceViewer) {
        ContentAssistant assistant = new ContentAssistant();
        assistant.setContentAssistProcessor(
                new ConanContentAssistProcessor(pythonMode),
                IDocument.DEFAULT_CONTENT_TYPE);
        assistant.enableAutoActivation(true);
        assistant.setAutoActivationDelay(200);
        assistant.setProposalPopupOrientation(IContentAssistant.PROPOSAL_OVERLAY);
        assistant.setInformationControlCreator(getInformationControlCreator(sourceViewer));
        return assistant;
    }

    @Override
    public IQuickAssistAssistant getQuickAssistAssistant(ISourceViewer sourceViewer) {
        QuickAssistAssistant assistant = new QuickAssistAssistant();
        assistant.setQuickAssistProcessor(new ConanQuickAssistProcessor(pythonMode));
        assistant.setInformationControlCreator(getInformationControlCreator(sourceViewer));
        return assistant;
    }

    @Override
    public IReconciler getReconciler(ISourceViewer sourceViewer) {
        ConanReconcilingStrategy strategy = new ConanReconcilingStrategy(editor);
        MonoReconciler reconciler = new MonoReconciler(strategy, false);
        reconciler.setDelay(500);
        return reconciler;
    }
}
