package org.eclipse.cmt.conan.cheatsheets.actions;

import org.eclipse.jface.action.Action;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.cheatsheets.ICheatSheetAction;
import org.eclipse.ui.cheatsheets.ICheatSheetManager;
import org.eclipse.ui.dialogs.PreferencesUtil;

/**
 * Interactive cheat sheet action supporting opening Conan preference pages or views.
 * param[0]: "preference" or "view"
 * param[1]: target preference page ID or view ID
 */
public class OpenConanToolAction extends Action implements ICheatSheetAction {

    @Override
    public void run(String[] params, ICheatSheetManager manager) {
        if (params == null || params.length < 2) {
            return;
        }
        String mode = params[0];
        String targetId = params[1];
        IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
        if (window == null) {
            return;
        }
        if ("preference".equalsIgnoreCase(mode)) {
            Shell shell = window.getShell();
            PreferencesUtil.createPreferenceDialogOn(shell, targetId, null, null).open();
            notifyResult(true);
        } else if ("view".equalsIgnoreCase(mode)) {
            try {
                IWorkbenchPage page = window.getActivePage();
                if (page != null) {
                    page.showView(targetId);
                    notifyResult(true);
                }
            } catch (Exception e) {
                notifyResult(false);
            }
        }
    }
}
