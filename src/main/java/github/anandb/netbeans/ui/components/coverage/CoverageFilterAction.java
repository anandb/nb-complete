package github.anandb.netbeans.ui.components.coverage;

import java.awt.Component;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collection;
import java.util.function.Function;
import java.util.logging.Level;

import javax.swing.AbstractAction;
import javax.swing.Icon;
import javax.swing.SwingUtilities;

import org.netbeans.api.project.Project;
import org.netbeans.api.project.ui.OpenProjects;
import org.openide.awt.ActionID;
import org.openide.util.Lookup;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.common.FeatureToolbarButton;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * BeanBot toolbar action that filters the Code Coverage report by fully qualified class
 * name. The filter text is persisted; applying it hands a reflective
 * {@link FilteringCoverageProvider} proxy to {@code CoverageManager.resultsUpdated(...)}
 * for every open project, so the stock coverage tab shows — and totals — only matching
 * rows. {@code gsf.codecoverage} is a friend-only module, so it is reached reflectively
 * (as in {@code CoverageReportToolProvider}) and no NetBeans source is modified.
 */
@ActionID(category = "Tools", id = "github.anandb.netbeans.ui.CoverageFilterAction")
public final class CoverageFilterAction extends AbstractAction implements Presenter.Toolbar {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = Logger.from(CoverageFilterAction.class);

    private static final String COVERAGE_MANAGER_CLASS =
            "org.netbeans.modules.gsf.codecoverage.api.CoverageManager";
    private static final String COVERAGE_PROVIDER_CLASS =
            "org.netbeans.modules.gsf.codecoverage.api.CoverageProvider";

    static final String INACTIVE_ICON = "filter.svg";
    static final String ACTIVE_ICON = "filter-active.svg";

    public CoverageFilterAction() {
        putValue(NAME, UIUtils.msg("CTL_CoverageFilterAction"));
        putValue(SHORT_DESCRIPTION, UIUtils.msg("CTL_CoverageFilterAction_Tip"));
        putValue(SMALL_ICON, ThemeManager.getIcon(INACTIVE_ICON, PluginSettings.getToolbarIconSize()));
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (!PluginSettings.isCoverageFilterEnabled()) {
            return;
        }
        Window owner = e.getSource() instanceof Component component
                ? SwingUtilities.getWindowAncestor(component) : null;
        CoverageFilterDialog dialog = new CoverageFilterDialog(owner, PluginSettings.getCoverageFilterText());
        dialog.setVisible(true);
        if (!dialog.isSubmitted()) {
            return;
        }
        PluginSettings.setCoverageFilterText(dialog.getFilterText());
        applyFilterToOpenProjects();
    }

    @Override
    public Component getToolbarPresenter() {
        return new ToolbarButton(this);
    }

    @FunctionalInterface
    interface ResultsRefresher {
        void refresh(Project project, Object provider) throws Exception;
    }

    static void applyFilterToOpenProjects() {
        ClassLoader cl = Lookup.getDefault().lookup(ClassLoader.class);
        if (cl == null) {
            cl = CoverageFilterAction.class.getClassLoader();
        }
        Class<?> managerApi;
        Class<?> providerApi;
        Object manager;
        Method resultsUpdated;
        try {
            managerApi = Class.forName(COVERAGE_MANAGER_CLASS, true, cl);
            providerApi = Class.forName(COVERAGE_PROVIDER_CLASS, true, cl);
            manager = managerApi.getField("INSTANCE").get(null);
            if (manager == null) {
                LOG.log(Level.WARNING, "NetBeans CoverageManager instance is unavailable; coverage filter not applied");
                return;
            }
            resultsUpdated = manager.getClass().getMethod("resultsUpdated", Project.class, providerApi);
        } catch (ClassNotFoundException ex) {
            LOG.log(Level.FINE, "NetBeans Code Coverage module not available; coverage filter not applied", ex);
            return;
        } catch (ReflectiveOperationException ex) {
            LOG.log(Level.WARNING, "Could not access NetBeans CoverageManager; coverage filter not applied", ex);
            return;
        }
        Class<?> providerType = providerApi;
        applyToProjects(Arrays.asList(OpenProjects.getDefault().getOpenProjects()),
                project -> project.getLookup().lookup(providerType),
                providerType,
                (project, provider) -> {
                    try {
                        resultsUpdated.invoke(manager, project, provider);
                    } catch (InvocationTargetException ex) {
                        Throwable cause = ex.getCause();
                        if (cause instanceof Exception causeException) {
                            throw causeException;
                        }
                        throw ex;
                    }
                });
    }

    static int applyToProjects(Collection<Project> projects,
                               Function<Project, Object> delegateLookup,
                               Class<?> providerApi,
                               ResultsRefresher refresher) {
        if (projects == null) {
            return 0;
        }
        int applied = 0;
        for (Project project : projects) {
            if (project == null) {
                continue;
            }
            try {
                Object delegate = delegateLookup.apply(project);
                if (delegate == null) {
                    continue;
                }
                Object provider = FilteringCoverageProvider.wrap(
                        delegate, providerApi, () -> PluginSettings.isCoverageFilterEnabled()
                                ? PluginSettings.getCoverageFilterText() : "");
                refresher.refresh(project, provider);
                applied++;
            } catch (Exception ex) {
                LOG.log(Level.WARNING, "Could not apply the coverage filter to {0}", project, ex);
            }
        }
        return applied;
    }

    /** BeanBot toolbar button; hidden while the feature is off, icon shows whether a filter is active. */
    static final class ToolbarButton extends FeatureToolbarButton {

        private static final long serialVersionUID = 1L;

        private final CoverageFilterAction action;

        ToolbarButton(CoverageFilterAction action) {
            super(action, PreferenceKeys.ACTIONS_COVERAGE_FILTER, PreferenceKeys.COVERAGE_FILTER_TEXT);
            this.action = action;
            refreshState();
        }

        @Override
        protected boolean isFeatureEnabled() {
            return PluginSettings.isCoverageFilterEnabled();
        }

        @Override
        protected void featureStateChanged(boolean wasEnabled, boolean enabled) {
            if (wasEnabled != enabled && getParent() != null) {
                applyFilterToOpenProjects();
            }
            String filter = PluginSettings.getCoverageFilterText();
            boolean active = !filter.isBlank();
            Icon icon = ThemeManager.getIcon(active ? ACTIVE_ICON : INACTIVE_ICON,
                    PluginSettings.getToolbarIconSize());
            setIcon(icon);
            setSelected(active);
            action.putValue(SMALL_ICON, icon);
            String tip = active
                    ? UIUtils.msg("CTL_CoverageFilterAction_TipActive", filter)
                    : UIUtils.msg("CTL_CoverageFilterAction_Tip");
            setToolTipText(tip);
            UIUtils.setAccessible(this, UIUtils.msg("CTL_CoverageFilterAction"), tip);
        }
    }
}
