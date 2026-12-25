package github.anandb.netbeans.tasks;

import static org.openide.util.NbBundle.getMessage;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import github.anandb.netbeans.model.TaskRecord;
import github.anandb.netbeans.model.TaskStatus;
import github.anandb.netbeans.pattern.PriorityPattern;

/**
 * Swing form for editing one task's fields. Owns the local components and
 * reports edits through the supplied callback without touching the store.
 */
final class TaskIssueForm {

    /** NATO phonetic words, indexed by letter (A=Alpha ... Z=Zulu). */
    private static final List<String> PRIORITIES = List.of(
        "Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel",
        "India", "Juliet", "Kilo", "Lima", "Mike", "November", "Oscar", "Papa",
        "Quebec", "Romeo", "Sierra", "Tango", "Uniform", "Victor", "Whiskey",
        "Xray", "Yankee", "Zulu"
    );

    private final Runnable onChange;
    private final Supplier<Set<String>> availableProjects;

    private JTextField summaryField;
    private JComboBox<TaskStatus> statusBox;
    private JComboBox<String> priorityBox;
    private TagsEditor tagsEditor;
    private ChipEditor projectsEditor;
    private JTextField estimateField;
    private JTextField consumedField;
    private JComponent component;
    private boolean populating;

    TaskIssueForm(Runnable onChange, Supplier<Set<String>> availableProjects) {
        this.onChange = onChange;
        this.availableProjects = availableProjects;
    }

    JComponent component() {
        if (component == null) {
            component = buildComponent();
        }
        return component;
    }

    private static String msg(String key) {
        return getMessage(TaskIssueForm.class, key);
    }

    String summary() {
        if (summaryField == null) {
            return "";
        }
        String text = summaryField.getText();
        if (Color.GRAY.equals(summaryField.getForeground()) && text.equals(summaryPlaceholder())) {
            return "";
        }
        return text.trim();
    }

    String status() {
        TaskStatus s = (TaskStatus) (statusBox == null ? null : statusBox.getSelectedItem());
        return s == null ? "" : s.value();
    }

    String priority() {
        if (priorityBox == null) {
            return "N";
        }
        return natoToLetter((String) priorityBox.getSelectedItem());
    }

    Set<String> tags() {
        return tagsEditor == null ? Set.of() : tagsEditor.getSelected();
    }

    Set<String> projects() {
        return projectsEditor == null ? Set.of() : projectsEditor.getSelected();
    }

    int estimate() {
        return parsePositive(estimateField);
    }

    int consumed() {
        return parsePositive(consumedField);
    }

    void populate(TaskRecord r) {
        if (r == null) {
            return;
        }
        populating = true;
        try {
            if (summaryField != null) {
                String s = r.summary() == null ? "" : r.summary();
                if (s.isEmpty()) {
                    summaryField.setForeground(Color.GRAY);
                    summaryField.setText(summaryPlaceholder());
                } else {
                    summaryField.setForeground(Color.BLACK);
                    summaryField.setText(s);
                }
            }
            if (statusBox != null) {
                statusBox.setSelectedItem(TaskStatus.fromValue(r.status()));
            }
            if (priorityBox != null) {
                priorityBox.setSelectedItem(letterToNato(r.priority()));
            }
            if (tagsEditor != null) {
                tagsEditor.setTags(String.join(", ", r.tags()));
            }
            if (projectsEditor != null) {
                projectsEditor.setSelected(Set.copyOf(r.projects()));
            }
            if (estimateField != null) {
                estimateField.setText(Integer.toString(r.estimate()));
            }
            if (consumedField != null) {
                consumedField.setText(Integer.toString(r.consumed()));
            }
        } finally {
            populating = false;
        }
    }

    private void notifyChange() {
        if (!populating) {
            onChange.run();
        }
    }

    /** Maps a NATO word to its uppercase letter (default N). The letter is just
     *  the word's first character, so no lookup is needed. */
    private static String natoToLetter(String nato) {
        if (nato == null || nato.isBlank()) {
            return "N";
        }
        char c = Character.toUpperCase(nato.trim().charAt(0));
        return (c >= 'A' && c <= 'Z') ? String.valueOf(c) : "N";
    }

    /** Maps an uppercase letter to its NATO word (default November). */
    private static String letterToNato(String letter) {
        if (letter == null) {
            return PRIORITIES.get(13); // N = November
        }
        String p = letter.trim().toUpperCase(Locale.ROOT);
        if (PriorityPattern.matches(p)) {
            return PRIORITIES.get(p.charAt(0) - 'A');
        }
        return PRIORITIES.get(13);
    }

    private static int parsePositive(JTextField f) {
        if (f == null) {
            return 0;
        }
        String v = f.getText().trim();
        if (v.isEmpty()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(v));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static String summaryPlaceholder() {
        return msg("PH_Summary");
    }

    private JComponent buildComponent() {
        summaryField = new JTextField(30);
        summaryField.setForeground(Color.GRAY);
        summaryField.setText(summaryPlaceholder());
        summaryField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                if (summaryField.getText().equals(summaryPlaceholder())) {
                    populating = true;
                    try {
                        summaryField.setText("");
                        summaryField.setForeground(Color.BLACK);
                    } finally {
                        populating = false;
                    }
                }
            }

            @Override
            public void focusLost(FocusEvent e) {
                if (summaryField.getText().isEmpty()) {
                    populating = true;
                    try {
                        summaryField.setForeground(Color.GRAY);
                        summaryField.setText(summaryPlaceholder());
                    } finally {
                        populating = false;
                    }
                }
            }
        });
        statusBox = new JComboBox<>(TaskStatus.values());
        statusBox.setRenderer(new TaskStatusRenderer());
        priorityBox = new JComboBox<>(PRIORITIES.toArray(String[]::new));
        priorityBox.setToolTipText(msg("TT_Priority"));
        tagsEditor = new TagsEditor();
        tagsEditor.setAvailableTags(Set.of(
            "bug", "documentation", "duplicate",
            "enhancement", "feedback", "home", "invalid", "wontfix", "work"));
        projectsEditor = new ChipEditor("+", msg("LBL_ChipProject"), availableProjects.get());
        estimateField = new JTextField(8);
        consumedField = new JTextField(8);

        DocumentListener dl = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                notifyChange();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                notifyChange();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                notifyChange();
            }
        };
        summaryField.getDocument().addDocumentListener(dl);
        estimateField.getDocument().addDocumentListener(dl);
        consumedField.getDocument().addDocumentListener(dl);
        priorityBox.addActionListener(ev -> notifyChange());
        statusBox.addActionListener(ev -> notifyChange());
        tagsEditor.addChangeListener(this::notifyChange);
        projectsEditor.addChangeListener(this::notifyChange);

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(3, 4, 3, 4);
        g.anchor = GridBagConstraints.WEST;

        // ── ChipEditor section ─────────────────────────────────────────
        // Summary, Tags, Projects: label in col 0, field spans cols 1–3
        // so the ChipEditor's internal dropdown sits at the right edge of
        // col 3 — aligned with Priority / Consumed below.
        addCell(panel, g, 0, 0, msg("LBL_Summary"), summaryField, true, 3);
        addCell(panel, g, 1, 0, msg("LBL_Tags"), tagsEditor, true, 3);
        addCell(panel, g, 2, 0, msg("LBL_Projects"), projectsEditor, true, 3);

        // ── Separator ─────────────────────────────────────────────────
        g.gridy = 3;
        g.gridx = 0;
        g.gridwidth = 4;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(6, 4, 2, 4);
        panel.add(new JSeparator(), g);
        g.insets = new Insets(3, 4, 3, 4);
        g.gridwidth = 1;

        // ── Controls section ──────────────────────────────────────────
        // Status + Priority on one row; Estimate + Consumed on the next.
        // This sub-panel uses weightx=0 on all columns so controls keep
        // their natural width; fill=HORIZONTAL makes each pair match
        // within its column.
        JPanel controls = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 4, 3, 4);
        gc.anchor = GridBagConstraints.WEST;
        addCell(controls, gc, 0, 0, msg("LBL_Status"), statusBox, true, 1);
        addCell(controls, gc, 0, 2, msg("LBL_Priority"), priorityBox, true, 1);
        addCell(controls, gc, 1, 0, msg("LBL_Estimate"), estimateField, true, 1);
        addCell(controls, gc, 1, 2, msg("LBL_Consumed"), consumedField, true, 1);

        g.gridy = 4;
        g.gridx = 0;
        g.gridwidth = 4;
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        g.anchor = GridBagConstraints.WEST;
        panel.add(controls, g);
        g.gridwidth = 1;

        // No in-form Save/Cancel buttons: the bugtracking framework supplies the
        // standard Save action (enabled when isChanged() reports a change) and
        // the close-time "Task has changes. Save?" prompt via IssueSavable.
        // Keeping to the framework's defaults avoids a competing Save path and
        // duplicate warn-on-close logic.

        // Wrap in a top-aligned BorderLayout so the form sits at the top of the
        // editor area and any extra vertical space falls below (not above) the
        // form, instead of the GridBagLayout panel being vertically centered.
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(panel, BorderLayout.NORTH);
        return wrapper;
    }

    /**
     * Adds a labelled cell at (row y, column-pair xPair). xPair 0 occupies
     * grid columns 0–1, xPair 2 occupies 2–3. {@code span} sets the field's
     * gridwidth (1 = single column, 3 = spans cols 1–3 for full-width rows).
     * {@code fill} stretches the field horizontally; when false the control
     * keeps its preferred size.
     */
    private static void addCell(JPanel panel, GridBagConstraints g, int y, int xPair,
            String label, JComponent field, boolean fill, int span) {
        g.gridy = y;
        g.gridx = xPair;
        g.gridwidth = 1;
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        g.anchor = GridBagConstraints.WEST;
        panel.add(new JLabel(label), g);
        g.gridx = xPair + 1;
        g.gridwidth = span;
        g.weightx = fill ? 1 : 0;
        g.fill = fill ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        g.anchor = GridBagConstraints.WEST;
        panel.add(field, g);
        g.gridwidth = 1; // reset for next call
    }

    /** Renders a {@link TaskStatus} using its title-case display label. */
    private static final class TaskStatusRenderer extends JLabel
            implements ListCellRenderer<TaskStatus> {

        @Override
        public Component getListCellRendererComponent(JList<? extends TaskStatus> list,
                TaskStatus value, int index, boolean isSelected, boolean cellHasFocus) {
            setText(value == null ? "" : value.value());
            if (isSelected) {
                setBackground(list.getSelectionBackground());
                setForeground(list.getSelectionForeground());
                setOpaque(true);
            } else {
                setBackground(list.getBackground());
                setForeground(list.getForeground());
                setOpaque(false);
            }
            return this;
        }
    }
}
