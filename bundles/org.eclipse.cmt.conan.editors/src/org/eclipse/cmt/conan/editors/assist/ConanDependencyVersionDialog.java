package org.eclipse.cmt.conan.editors.assist;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanVersionRange;
import org.eclipse.cmt.conan.core.updates.SemVer;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/**
 * Interactive dialog for selecting or updating a Conan package dependency and its version specification:
 * <ul>
 *   <li>Exact version: {@code fmt/11.0.2}</li>
 *   <li>Patch version range: {@code fmt/11.0} (or Conan tilde syntax {@code fmt/[~11.0]})</li>
 *   <li>Bounded range version: {@code fmt/[<12.0>=11.0]}</li>
 * </ul>
 * Also surfaces one-click update proposals when newer in-range or outside-range versions exist.
 */
public class ConanDependencyVersionDialog extends TitleAreaDialog {

    private static final List<String> POPULAR_PACKAGES = List.of(
            "fmt", "spdlog", "nlohmann_json", "gtest", "benchmark", "catch2",
            "boost", "zlib", "openssl", "protobuf", "grpc", "eigen", "cmake", "ninja");

    private final String initialPackageName;
    private final String initialVersionSpec;
    private final List<String> initialVersions;

    private Combo packageCombo;
    private Button fetchBtn;
    private Label fetchStatusLabel;

    private Button exactRadio;
    private Combo exactVersionCombo;

    private Button patchRadio;
    private Combo patchMinorCombo;
    private Button useTildePatchCheck;

    private Button rangeRadio;
    private Combo lowerOpCombo;
    private Combo lowerVerCombo;
    private Combo upperOpCombo;
    private Combo upperVerCombo;
    private Button upperFirstCheck;

    private org.eclipse.swt.widgets.List proposalsList;
    private List<ConanVersionRange.VersionProposal> currentProposals = List.of();

    private Text previewText;
    private Label matchingVersionsLabel;

    private List<String> availableVersions = new ArrayList<>();
    private String selectedPackageName = "";
    private String selectedVersionSpec = "";
    private boolean updatingUi = false;

    public ConanDependencyVersionDialog(
            Shell parentShell,
            String initialPackageName,
            String initialVersionSpec,
            List<String> initialVersions) {
        super(parentShell);
        this.initialPackageName = initialPackageName != null ? initialPackageName.trim() : "";
        this.initialVersionSpec = initialVersionSpec != null ? initialVersionSpec.trim() : "";
        this.initialVersions = initialVersions != null ? new ArrayList<>(initialVersions) : new ArrayList<>();
        setShellStyle(getShellStyle() | SWT.RESIZE);
    }

    @Override
    public void create() {
        super.create();
        setTitle("Select Conan Package & Version Range");
        setMessage("Choose package and exact version (pkg/M.m.p), patch range (pkg/M.m), or bounded range (pkg/[<max>=min]).");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite container = new Composite(area, SWT.NONE);
        container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        container.setLayout(new GridLayout(3, false));

        // 1. Package selection row
        new Label(container, SWT.NONE).setText("Package:");
        packageCombo = new Combo(container, SWT.DROP_DOWN);
        packageCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        populatePackageChoices();
        if (!initialPackageName.isEmpty()) {
            packageCombo.setText(initialPackageName);
        }
        fetchBtn = new Button(container, SWT.PUSH);
        fetchBtn.setText("Fetch Versions");
        fetchBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> fetchVersionsAsync()));

        new Label(container, SWT.NONE);
        fetchStatusLabel = new Label(container, SWT.NONE);
        fetchStatusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        // 2. Version format mode group
        Group modeGroup = new Group(container, SWT.NONE);
        modeGroup.setText("Version / Range Format");
        modeGroup.setLayout(new GridLayout(3, false));
        modeGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        // Exact version row
        exactRadio = new Button(modeGroup, SWT.RADIO);
        exactRadio.setText("Exact version (M.m.p):");
        exactVersionCombo = new Combo(modeGroup, SWT.DROP_DOWN);
        exactVersionCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        // Patch range row
        patchRadio = new Button(modeGroup, SWT.RADIO);
        patchRadio.setText("Patch range (M.m):");
        patchMinorCombo = new Combo(modeGroup, SWT.DROP_DOWN);
        patchMinorCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        useTildePatchCheck = new Button(modeGroup, SWT.CHECK);
        useTildePatchCheck.setText("Use [~M.m]");

        // Bounded range row
        rangeRadio = new Button(modeGroup, SWT.RADIO);
        rangeRadio.setText("Range version ([<max>=min]):");
        Composite rangeRow = new Composite(modeGroup, SWT.NONE);
        rangeRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        GridLayout rl = new GridLayout(5, false);
        rl.marginWidth = 0;
        rl.marginHeight = 0;
        rangeRow.setLayout(rl);

        lowerOpCombo = new Combo(rangeRow, SWT.DROP_DOWN | SWT.READ_ONLY);
        lowerOpCombo.setItems(">=", ">");
        lowerOpCombo.select(0);
        lowerVerCombo = new Combo(rangeRow, SWT.DROP_DOWN);
        lowerVerCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        upperOpCombo = new Combo(rangeRow, SWT.DROP_DOWN | SWT.READ_ONLY);
        upperOpCombo.setItems("<", "<=");
        upperOpCombo.select(0);
        upperVerCombo = new Combo(rangeRow, SWT.DROP_DOWN);
        upperVerCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        upperFirstCheck = new Button(rangeRow, SWT.CHECK);
        upperFirstCheck.setText("[<max>=min]");
        upperFirstCheck.setSelection(true);

        // 3. Update proposals group
        Group proposalsGroup = new Group(container, SWT.NONE);
        proposalsGroup.setText("Update Proposals (double-click to apply)");
        proposalsGroup.setLayout(new GridLayout(1, false));
        GridData propGd = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
        propGd.heightHint = 110;
        proposalsGroup.setLayoutData(propGd);

        proposalsList = new org.eclipse.swt.widgets.List(proposalsGroup, SWT.BORDER | SWT.SINGLE | SWT.V_SCROLL);
        proposalsList.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        proposalsList.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> applySelectedProposal()));

        // 4. Live preview + matching versions
        Group previewGroup = new Group(container, SWT.NONE);
        previewGroup.setText("Resulting Dependency Reference");
        previewGroup.setLayout(new GridLayout(2, false));
        previewGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        new Label(previewGroup, SWT.NONE).setText("Reference:");
        previewText = new Text(previewGroup, SWT.BORDER);
        previewText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        new Label(previewGroup, SWT.NONE).setText("Matching versions:");
        matchingVersionsLabel = new Label(previewGroup, SWT.WRAP);
        GridData matchGd = new GridData(SWT.FILL, SWT.CENTER, true, false);
        matchGd.widthHint = 460;
        matchingVersionsLabel.setLayoutData(matchGd);

        // Wire listeners
        packageCombo.addModifyListener(_ -> {
            if (!updatingUi) {
                loadCachedVersionsForCurrentPackage();
                updatePreviewFromControls();
            }
        });
        SelectionListener modeListener = SelectionListener.widgetSelectedAdapter(_ -> {
            updateControlEnablement();
            updatePreviewFromControls();
        });
        exactRadio.addSelectionListener(modeListener);
        patchRadio.addSelectionListener(modeListener);
        rangeRadio.addSelectionListener(modeListener);
        useTildePatchCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updatePreviewFromControls()));
        upperFirstCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updatePreviewFromControls()));
        lowerOpCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updatePreviewFromControls()));
        upperOpCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updatePreviewFromControls()));

        exactVersionCombo.addModifyListener(_ -> {
            if (!updatingUi) {
                updatePreviewFromControls();
            }
        });
        patchMinorCombo.addModifyListener(_ -> {
            if (!updatingUi) {
                updatePreviewFromControls();
            }
        });
        lowerVerCombo.addModifyListener(_ -> {
            if (!updatingUi) {
                updatePreviewFromControls();
            }
        });
        upperVerCombo.addModifyListener(_ -> {
            if (!updatingUi) {
                updatePreviewFromControls();
            }
        });
        previewText.addModifyListener(_ -> {
            if (!updatingUi) {
                updateMatchingVersionsSummary();
                validateDialog();
            }
        });

        // Initialize versions & mode from current selection
        loadInitialVersionsAndState();
        return area;
    }

    private void populatePackageChoices() {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(POPULAR_PACKAGES);
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null) {
            if (core.getPackageCatalogService() != null) {
                names.addAll(core.getPackageCatalogService().getSnapshot().getAllPackageNames());
            }
            if (core.getWorkspaceManager() != null) {
                for (ConanProjectModel m : core.getWorkspaceManager().getAllModels()) {
                    if (m.getRecipeInfo() != null && !m.getRecipeInfo().packageName().isBlank()) {
                        names.add(m.getRecipeInfo().packageName());
                    }
                }
            }
        }
        if (!initialPackageName.isEmpty()) {
            names.add(initialPackageName);
        }
        packageCombo.setItems(names.toArray(String[]::new));
    }

    private void loadInitialVersionsAndState() {
        updatingUi = true;
        try {
            if (!initialVersions.isEmpty()) {
                availableVersions = ConanVersionRange.sortVersionStringsDescending(initialVersions);
            } else {
                loadCachedVersionsOnly();
            }
            populateVersionCombos();
            applyInitialSpecToControls(initialVersionSpec);
            updateControlEnablement();
            refreshProposalsList();
        } finally {
            updatingUi = false;
        }
        updatePreviewFromControls();
        if (!initialPackageName.isEmpty() && availableVersions.isEmpty()) {
            // Automatically fetch available versions for the requested package from configured remotes
            fetchVersionsAsync();
        } else if (!availableVersions.isEmpty()) {
            fetchStatusLabel.setText(availableVersions.size() + " available version(s) loaded for '" + initialPackageName + "'.");
        }
    }

    private void loadCachedVersionsOnly() {
        String pkg = packageCombo.getText().trim();
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getPackageCatalogService() != null && !pkg.isEmpty()) {
            availableVersions = core.getPackageCatalogService().getSnapshot().getMergedVersionsForPackage(pkg);
        } else {
            availableVersions = List.of();
        }
    }

    private void loadCachedVersionsForCurrentPackage() {
        updatingUi = true;
        try {
            loadCachedVersionsOnly();
            // Clear stale version text from any previously selected package
            exactVersionCombo.setText("");
            patchMinorCombo.setText("");
            lowerVerCombo.setText("");
            upperVerCombo.setText("");
            populateVersionCombos();
            refreshProposalsList();
            String pkg = packageCombo.getText().trim();
            fetchStatusLabel.setText(availableVersions.isEmpty()
                    ? "No cached versions for '" + pkg + "' — click 'Fetch Versions' to query remotes."
                    : availableVersions.size() + " cached version(s) found for '" + pkg + "'.");
        } finally {
            updatingUi = false;
        }
    }

    private void populateVersionCombos() {
        List<SemVer> sorted = ConanVersionRange.sortVersionsDescending(availableVersions, false);
        String prevExact = exactVersionCombo.getText();
        String prevPatch = patchMinorCombo.getText();
        String prevLower = lowerVerCombo.getText();
        String prevUpper = upperVerCombo.getText();

        exactVersionCombo.removeAll();
        patchMinorCombo.removeAll();
        lowerVerCombo.removeAll();
        upperVerCombo.removeAll();

        Set<String> minorBases = new LinkedHashSet<>();
        Set<String> upperCandidates = new LinkedHashSet<>();
        for (SemVer sv : sorted) {
            exactVersionCombo.add(sv.getRaw());
            minorBases.add(sv.getMajor() + "." + sv.getMinor());
            upperCandidates.add((sv.getMajor() + 1) + ".0");
            upperCandidates.add(sv.getMajor() + "." + (sv.getMinor() + 1));
        }
        // When no remote versions are loaded yet, seed from this package's own initialVersionSpec (if matching package)
        if (sorted.isEmpty() && packageCombo.getText().trim().equalsIgnoreCase(initialPackageName)) {
            ConanVersionRange initRange = ConanVersionRange.parse(initialVersionSpec);
            SemVer base = initRange.getExactVersion() != null ? initRange.getExactVersion() : initRange.getLowerBound();
            if (base != null) {
                exactVersionCombo.add(base.getRaw());
                minorBases.add(base.getMajor() + "." + base.getMinor());
                upperCandidates.add((base.getMajor() + 1) + ".0");
                upperCandidates.add(base.getMajor() + "." + (base.getMinor() + 1));
            }
        }
        for (String mb : minorBases) {
            patchMinorCombo.add(mb);
            lowerVerCombo.add(mb);
        }
        for (String uc : upperCandidates) {
            upperVerCombo.add(uc);
        }

        if (!prevExact.isBlank()) {
            exactVersionCombo.setText(prevExact);
        } else if (exactVersionCombo.getItemCount() > 0) {
            exactVersionCombo.select(0);
        }
        if (!prevPatch.isBlank()) {
            patchMinorCombo.setText(prevPatch);
        } else if (patchMinorCombo.getItemCount() > 0) {
            patchMinorCombo.select(0);
        }
        if (!prevLower.isBlank()) {
            lowerVerCombo.setText(prevLower);
        } else if (lowerVerCombo.getItemCount() > 0) {
            lowerVerCombo.select(0);
        }
        if (!prevUpper.isBlank()) {
            upperVerCombo.setText(prevUpper);
        } else if (upperVerCombo.getItemCount() > 0) {
            upperVerCombo.select(0);
        }
    }

    private void applyInitialSpecToControls(String spec) {
        ConanVersionRange parsed = ConanVersionRange.parse(spec);
        exactRadio.setSelection(false);
        patchRadio.setSelection(false);
        rangeRadio.setSelection(false);

        if (parsed.getFormatKind() == ConanVersionRange.FormatKind.BOUNDED_RANGE) {
            rangeRadio.setSelection(true);
            if (parsed.getLowerBound() != null) {
                lowerVerCombo.setText(parsed.getLowerBound().getMajor() + "." + parsed.getLowerBound().getMinor());
            }
            if (parsed.getUpperBound() != null) {
                upperVerCombo.setText(parsed.getUpperBound().getMajor() + "." + parsed.getUpperBound().getMinor());
                upperOpCombo.setText(parsed.isUpperBoundExclusive() ? "<" : "<=");
            }
        } else if (parsed.getFormatKind() == ConanVersionRange.FormatKind.PATCH_RANGE) {
            patchRadio.setSelection(true);
            useTildePatchCheck.setSelection(spec.startsWith("[~"));
            if (parsed.getLowerBound() != null) {
                patchMinorCombo.setText(parsed.getLowerBound().getMajor() + "." + parsed.getLowerBound().getMinor());
            }
        } else if (parsed.getFormatKind() == ConanVersionRange.FormatKind.EXACT) {
            exactRadio.setSelection(true);
            exactVersionCombo.setText(spec);
        } else {
            // Default to bounded range when no spec is given
            rangeRadio.setSelection(true);
        }
    }

    private void updateControlEnablement() {
        boolean isExact = exactRadio.getSelection();
        boolean isPatch = patchRadio.getSelection();
        boolean isRange = rangeRadio.getSelection();

        exactVersionCombo.setEnabled(isExact);
        patchMinorCombo.setEnabled(isPatch);
        useTildePatchCheck.setEnabled(isPatch);
        lowerOpCombo.setEnabled(isRange);
        lowerVerCombo.setEnabled(isRange);
        upperOpCombo.setEnabled(isRange);
        upperVerCombo.setEnabled(isRange);
        upperFirstCheck.setEnabled(isRange);
    }

    private void refreshProposalsList() {
        proposalsList.removeAll();
        String pkg = packageCombo.getText().trim();
        if (availableVersions.isEmpty()) {
            currentProposals = List.of();
            return;
        }
        // Only evaluate against initialVersionSpec if still editing the initial package
        ConanVersionRange current = pkg.equalsIgnoreCase(initialPackageName)
                ? ConanVersionRange.parse(initialVersionSpec)
                : ConanVersionRange.parse("");
        if (current.isValid()) {
            ConanVersionRange.EvaluationResult eval = current.evaluate(availableVersions, null);
            currentProposals = eval.proposals();
        } else {
            currentProposals = ConanVersionRange.buildSelectionProposals(pkg, availableVersions);
        }
        for (ConanVersionRange.VersionProposal p : currentProposals) {
            String tag = p.inRangeUpdate() ? "[In-Range] " : "";
            proposalsList.add(tag + p.label());
        }
    }

    private void applySelectedProposal() {
        int idx = proposalsList.getSelectionIndex();
        if (idx < 0 || idx >= currentProposals.size()) {
            return;
        }
        ConanVersionRange.VersionProposal p = currentProposals.get(idx);
        updatingUi = true;
        try {
            applyInitialSpecToControls(p.versionSpec());
            updateControlEnablement();
            String pkg = packageCombo.getText().trim();
            previewText.setText(pkg.isEmpty() ? p.versionSpec() : pkg + "/" + p.versionSpec());
        } finally {
            updatingUi = false;
        }
        updateMatchingVersionsSummary();
        validateDialog();
    }

    private void updatePreviewFromControls() {
        String pkg = packageCombo.getText().trim();
        String spec;
        if (exactRadio.getSelection()) {
            spec = exactVersionCombo.getText().trim();
        } else if (patchRadio.getSelection()) {
            String base = patchMinorCombo.getText().trim();
            spec = useTildePatchCheck.getSelection() ? "[~" + base + "]" : base;
        } else {
            spec = ConanVersionRange.formatCustomBoundedRange(
                    lowerOpCombo.getText(),
                    lowerVerCombo.getText(),
                    upperOpCombo.getText(),
                    upperVerCombo.getText(),
                    upperFirstCheck.getSelection());
        }
        updatingUi = true;
        try {
            previewText.setText(pkg.isEmpty() ? spec : pkg + "/" + spec);
        } finally {
            updatingUi = false;
        }
        updateMatchingVersionsSummary();
        validateDialog();
    }

    private void updateMatchingVersionsSummary() {
        String ref = previewText.getText().trim();
        int slash = ref.indexOf('/');
        String spec = slash >= 0 ? ref.substring(slash + 1).trim() : ref;
        ConanVersionRange range = ConanVersionRange.parse(spec);
        if (!range.isValid()) {
            matchingVersionsLabel.setText("Invalid version or range syntax.");
            return;
        }
        if (availableVersions.isEmpty()) {
            matchingVersionsLabel.setText("Valid syntax (" + range.getFormatKind() + "). Click 'Fetch Versions' to verify matches.");
            return;
        }
        List<String> matches = new ArrayList<>();
        for (SemVer sv : ConanVersionRange.sortVersionsDescending(availableVersions, false)) {
            if (range.matches(sv)) {
                matches.add(sv.getRaw());
            }
        }
        if (matches.isEmpty()) {
            matchingVersionsLabel.setText("No available versions currently match '" + spec + "'.");
        } else {
            int show = Math.min(8, matches.size());
            String suffix = matches.size() > show ? " (+" + (matches.size() - show) + " more)" : "";
            matchingVersionsLabel.setText(matches.size() + " match(es): "
                    + String.join(", ", matches.subList(0, show)) + suffix);
        }
    }

    private void fetchVersionsAsync() {
        String pkg = packageCombo.getText().trim();
        if (pkg.isEmpty()) {
            setErrorMessage("Enter a package name first (e.g. fmt).");
            return;
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        fetchBtn.setEnabled(false);
        fetchStatusLabel.setText("Querying configured Conan repositories for '" + pkg + "'...");
        ConanPackageCatalogService catalog = core.getPackageCatalogService();

        Job job = Job.create("Fetching Conan versions for " + pkg, monitor -> {
            List<String> versions = catalog.queryAndCachePackageVersions(pkg, monitor);
            Display.getDefault().asyncExec(() -> {
                if (getShell() == null || getShell().isDisposed()) {
                    return;
                }
                fetchBtn.setEnabled(true);
                if (!pkg.equalsIgnoreCase(packageCombo.getText().trim())) {
                    return;
                }
                updatingUi = true;
                try {
                    availableVersions = versions;
                    populateVersionCombos();
                    refreshProposalsList();
                    fetchStatusLabel.setText(versions.isEmpty()
                            ? "No versions found for '" + pkg + "' on enabled remotes."
                            : "Fetched " + versions.size() + " version(s) for '" + pkg + "'.");
                } finally {
                    updatingUi = false;
                }
                updatePreviewFromControls();
            });
            return Status.OK_STATUS;
        });
        job.setUser(false);
        job.schedule();
    }

    private void validateDialog() {
        String ref = previewText.getText().trim();
        int slash = ref.indexOf('/');
        if (slash <= 0 || slash >= ref.length() - 1) {
            setErrorMessage("Reference must be in 'package/version' format (e.g. fmt/11.0.2 or fmt/[<12.0>=11.0]).");
            setOkEnabled(false);
            return;
        }
        String spec = ref.substring(slash + 1).trim();
        if (!ConanVersionRange.parse(spec).isValid()) {
            setErrorMessage("Unrecognized Conan version or range: '" + spec + "'.");
            setOkEnabled(false);
            return;
        }
        setErrorMessage(null);
        setOkEnabled(true);
    }

    private void setOkEnabled(boolean enabled) {
        Button ok = getButton(IDialogConstants.OK_ID);
        if (ok != null && !ok.isDisposed()) {
            ok.setEnabled(enabled);
        }
    }

    @Override
    protected void okPressed() {
        String ref = previewText.getText().trim();
        int slash = ref.indexOf('/');
        if (slash > 0 && slash < ref.length() - 1) {
            selectedPackageName = ref.substring(0, slash).trim();
            selectedVersionSpec = ref.substring(slash + 1).trim();
        }
        super.okPressed();
    }

    public String getSelectedPackageName() {
        return selectedPackageName;
    }

    public String getSelectedVersionSpec() {
        return selectedVersionSpec;
    }

    public String getSelectedFullReference() {
        return selectedPackageName + "/" + selectedVersionSpec;
    }
}
