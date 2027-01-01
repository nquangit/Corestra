package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.actions.CredentialCopyAction;
import dev.nquangit.corestra.actions.CredentialCopyAction.Entry;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.http.cookie.CookieJar;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.session.StateEntry;
import dev.nquangit.corestra.session.StateEntry.Bucket;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.Chevron;
import dev.nquangit.corestra.ui.component.EmptyStateCard;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.FocusRing;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.PaintedHints;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.RowMore;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.util.UniqueLabels;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.TransferHandler;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Read-only Auth Profile values. While showing, one tick snapshots the profiles and repaints visible codes. */
public final class CredentialsView extends JPanel {
    private static final String FOLDS_PREF = "corestra.credentials.collapsed";
    private static final String SESSION_SUFFIX = "/session";
    private static final String TOKENS = "Tokens and cookies";
    private static final String FILTER_FOLD_REASON = "Clear the filter to change folds";
    private static final int COPIED_MILLIS = 2_000;

    private final Supplier<List<AuthProvider>> providers;
    private final Supplier<List<AuthProfile>> profiles;
    private final Consumer<String> clipboard;
    private final LongSupplier clock;
    private final Set<String> folds = new LinkedHashSet<>();
    private final Map<RowId, RowId> foldedSelection = new HashMap<>();
    private final Map<RowId, Copied> copied = new HashMap<>();
    private final Rows model = new Rows();
    private final JList<Object> list = new JList<>(model) {
        @Override public boolean getScrollableTracksViewportWidth() { return true; }

        @Override public String getToolTipText(MouseEvent event) { return PaintedHints.inList(this, event.getPoint()); }

        @Override public void setFixedCellHeight(int height) { super.setFixedCellHeight(-1); }

        @Override public void setBounds(int x, int y, int width, int height) {
            int before = getWidth();
            super.setBounds(x, y, width, height);
            if (width != before) model.remeasure();
        }

        @Override protected void processMouseEvent(MouseEvent event) {
            if (SwingUtilities.isLeftMouseButton(event) && !event.isPopupTrigger()) {
                if (event.getID() == MouseEvent.MOUSE_PRESSED) {
                    int index = locationToIndex(event.getPoint());
                    Rectangle cell = index < 0 ? null : getCellBounds(index, index);
                    if (isEnabled() && cell != null && cell.contains(event.getPoint())
                            && getComponentAt(event.getPoint()) == this) {
                        requestFocusInWindow();
                        Row row = (Row) model.get(index);
                        if (row instanceof Heading heading) fold(heading, !heading.folded());
                        else {
                            setSelectedIndex(index);
                            copy((Value) row);
                        }
                    }
                    return;
                }
            }
            super.processMouseEvent(event);
        }
    };
    private final JScrollPane scroll = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
            JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    private final FilterField filter = new FilterField("Filter credentials", this, query -> refresh());
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final JLabel hidden = new JLabel();
    private final JLabel noCredentials = new JLabel() {
        @Override public Color getForeground() { return UiPalette.muted(); }
        @Override public String getToolTipText(MouseEvent event) {
            return getFontMetrics(getFont()).stringWidth(getText()) > getWidth() - getInsets().left - getInsets().right
                    ? Tooltips.text(getText()) : null;
        }
    };
    private final Timer ticker = new Timer(1_000, event -> tick());
    private BiConsumer<String, String> prefWriter = (key, value) -> { };
    /** Every key "Collapse all" folds: groups and people. */
    private List<String> foldKeys = List.of();
    /** Person id → heading of the group (company) it stands under; empty while no profile has a group. */
    private Map<String, RowId> companies = Map.of();

    /** Clipboard, clock, profile navigation and live snapshot suppliers are supplied by the workspace. */
    public CredentialsView(Supplier<List<AuthProvider>> providers, Supplier<List<AuthProfile>> profiles,
                           Consumer<String> openAuthProfile, Consumer<String> clipboard, LongSupplier clock) {
        super(new BorderLayout(0, 6));
        this.providers = providers;
        this.profiles = profiles;
        this.clipboard = clipboard;
        this.clock = clock;
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new Renderer());
        list.getAccessibleContext().setAccessibleName("Credential values by Auth Profile");
        list.setTransferHandler(new TransferHandler(null)); // the default JList handler exports the row's text
        RowActions.on(list)
                .item("Copy value", RowActions.menuShortcut(KeyEvent.VK_C, 0), this::copySelected)
                    .group(MenuGroup.CLIPBOARD).hiddenWhen(() -> !(selected() instanceof Value))
                    .blockedBy(() -> selected() instanceof Value value ? value.problem() : null)
                .item("Open Auth Profile", () -> openAuthProfile.accept(selected().id().person()))
                    .hiddenWhen(() -> selected() instanceof Heading heading && heading.companyHeading())
                .add("Collapse all groups", () -> foldAll(true)).group(MenuGroup.EDIT).blockedBy(this::filterFoldReason)
                .add("Expand all groups", () -> foldAll(false)).group(MenuGroup.EDIT).blockedBy(this::filterFoldReason)
                .install();
        bind("ENTER", () -> { if (selected() instanceof Value) copySelected(); else toggleHeading(); });
        bind("SPACE", this::toggleHeading);
        bind("LEFT", () -> direction(true));
        bind("RIGHT", () -> direction(false));

        scroll.setBorder(BorderFactory.createEmptyBorder());
        body.add(scroll, "rows");
        var showAll = StyledButton.neutral("Show all");
        showAll.addActionListener(event -> filter.setText(""));
        JPanel filtered = new JPanel(new WrapLayout(FlowLayout.CENTER, 8, 12));
        filtered.add(hidden);
        filtered.add(showAll);
        body.add(filtered, "filtered");
        var open = StyledButton.primary("Open Auth Profiles");
        open.addActionListener(event -> openAuthProfile.accept(""));
        body.add(EmptyStateCard.create("No credentials yet", "Add login values to an Auth Profile or acquire a session.", open), "empty");
        noCredentials.setBorder(BorderFactory.createEmptyBorder(0, 12, 6, 12));
        noCredentials.setToolTipText("");
        noCredentials.setVisible(false);
        filter.setVisible(false);
        add(filter, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        add(noCredentials, BorderLayout.SOUTH);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) {
                tick();
                ticker.start();
            } else ticker.stop();
        });
    }

    /** Restores and saves person folds and open session lists in user preferences. */
    public void usePreferences(Function<String, String> reader, BiConsumer<String, String> writer) {
        folds.clear();
        String stored = reader.apply(FOLDS_PREF);
        if (stored != null) stored.lines().filter(key -> !key.isBlank()).forEach(folds::add);
        prefWriter = writer;
        if (isShowing()) refresh();
    }

    @Override public void removeNotify() {
        ticker.stop();
        super.removeNotify();
    }

    void refresh() {
        String query = filter.filter();
        long now = clock.getAsLong();
        List<Row> rows = new ArrayList<>();
        List<String> people = new ArrayList<>();
        List<String> empty = new ArrayList<>();
        List<AuthProvider> known = providers.get();
        Map<String, AuthProvider> byId = new HashMap<>();
        known.forEach(provider -> byId.put(provider.id(), provider));
        // group (company) → its people, who is in none last
        Map<String, List<AuthProfile>> sections = new java.util.LinkedHashMap<>();
        Map<String, String> providerTitles = new HashMap<>();
        for (Object row : ProfileRows.rows(known, profiles.get())) {
            if (!(row instanceof ProfileRows.Header header)) continue;
            sections.computeIfAbsent(header.group(), name -> new ArrayList<>()).addAll(header.profiles());
            header.profiles().forEach(profile -> providerTitles.put(profile.id(),
                    header.group().isEmpty() ? header.title() : ProfileRows.providerName(profile, byId)));
        }
        boolean grouped = sections.keySet().stream().anyMatch(name -> !name.isEmpty());
        Map<String, RowId> companyOf = new HashMap<>();
        List<String> companyKeys = new ArrayList<>();
        int shown = 0;
        for (Map.Entry<String, List<AuthProfile>> section : sections.entrySet()) {
            String company = section.getKey();
            String companyKey = ProfileRows.groupKey(company);
            boolean companyFolded = grouped && query.isEmpty() && folds.contains(companyKey);
            List<Row> sectionRows = new ArrayList<>();
            int inSection = 0;
            int expired = 0;
            List<String> labels = UniqueLabels.of(section.getValue().stream().map(AuthProfile::name).toList());
            for (int person = 0; person < labels.size(); person++) {
                AuthProfile profile = section.getValue().get(person);
                String name = labels.get(person);
                String fullName = AuthProfile.label(name, company);
                String provider = providerTitles.get(profile.id());
                List<Entry> credentials = CredentialCopyAction.entries(fullName, profile);
                List<StateEntry> session = sessionEntries(profile.state());
                if (credentials.isEmpty() && session.isEmpty()) {
                    empty.add(fullName);
                    continue;
                }
                people.add(profile.id());
                boolean wholePerson = matches(query, name) || matches(query, profile.role()) || matches(query, provider) || matches(query, company);
                List<Entry> loginMatches = wholePerson ? credentials
                        : credentials.stream().filter(value -> matches(query, value.key())).toList();
                List<StateEntry> sessionMatches = query.isEmpty() ? session
                        : session.stream().filter(value -> matches(query, label(value))).toList();
                if (!wholePerson && loginMatches.isEmpty() && sessionMatches.isEmpty()) continue;
                shown++;
                inSection++;
                if (grouped) companyOf.put(profile.id(), RowId.company(companyKey));
                AuthProfilesPanel.AuthStateLabel state = AuthProfilesPanel.authState(profile, byId.get(profile.providerId()), now);
                if (state.tone() == UiPalette.Tone.BAD || state.tone() == UiPalette.Tone.WARN) expired++;
                if (companyFolded) continue;
                boolean personFolded = query.isEmpty() && folds.contains(profile.id());
                int count = loginMatches.size() + (wholePerson ? session.size() : sessionMatches.size());
                sectionRows.add(new Heading(RowId.person(profile.id()), name, profile.role(), profile.enabled(), provider,
                        null, "", profile.name(), count, personFolded));
                if (personFolded) continue;
                for (Entry entry : loginMatches) sectionRows.add(loginRow(profile.id(), entry));
                if (!session.isEmpty() && (wholePerson || !sessionMatches.isEmpty())) {
                    boolean sessionOpen = query.isEmpty() ? folds.contains(profile.id() + SESSION_SUFFIX) : !sessionMatches.isEmpty();
                    sectionRows.add(new Heading(RowId.session(profile.id()), name, "", true,
                            ProfileRowRenderer.pillText(profile, state, now), state.tone(), state.text(), "",
                            wholePerson ? session.size() : sessionMatches.size(), !sessionOpen));
                    if (sessionOpen) {
                        for (StateEntry value : wholePerson ? session : sessionMatches) {
                            String place = value.bucket() == Bucket.JAR_COOKIE ? value.place() : "";
                            RowId id = new RowId(profile.id(), value.bucket().name(), value.key(), place);
                            Entry entry = new Entry(fullName, profile.role(), label(value), value.value(), profile.enabled(), false);
                            sectionRows.add(new Value(id, entry, null, 2_000));
                        }
                    }
                }
            }
            if (grouped && inSection > 0) {
                companyKeys.add(companyKey);
                boolean attention = companyFolded && expired > 0;
                rows.add(new Heading(RowId.company(companyKey), dev.nquangit.corestra.util.Groups.heading(company), "", true,
                        attention ? expired + " expired" : "", attention ? UiPalette.Tone.BAD : null,
                        attention ? expired + " expired" : "", "", inSection, companyFolded));
            }
            rows.addAll(sectionRows);
        }
        companies = companyOf;
        foldKeys = java.util.stream.Stream.concat(companyKeys.stream(), people.stream()).toList();
        replaceRows(rows);
        filter.setVisible(people.size() >= FilterField.FROM || !query.isEmpty());
        filter.setCount(shown, people.size());
        hidden.setText(people.size() + " hidden");
        cards.show(body, people.isEmpty() ? "empty" : rows.isEmpty() ? "filtered" : "rows");
        String footer = empty.isEmpty() ? "" : "No credentials: " + String.join(", ", empty);
        if (!footer.equals(noCredentials.getText())) noCredentials.setText(footer);
        noCredentials.setVisible(!footer.isEmpty());
    }

    private static boolean matches(String query, String text) {
        return text.toLowerCase(Locale.ROOT).contains(query);
    }

    private static List<StateEntry> sessionEntries(AuthState state) {
        List<StateEntry> values = new ArrayList<>();
        state.variables().forEach((key, value) -> {
            if (!CookieJar.KEY.equals(key)) values.add(new StateEntry(Bucket.VARIABLE, key, value));
        });
        state.headers().forEach((key, value) -> values.add(new StateEntry(Bucket.HEADER, key, value)));
        state.cookies().forEach((key, value) -> values.add(new StateEntry(Bucket.COOKIE, key, value)));
        StateEntry.cookies(state.variables().get(CookieJar.KEY)).stream().filter(value -> !value.deleted()).forEach(values::add);
        return values.stream().filter(value -> !value.value().isBlank()).toList();
    }

    private static String label(StateEntry value) {
        return switch (value.bucket()) {
            case HEADER, COOKIE -> value.bucket().label() + " " + value.key();
            case JAR_COOKIE -> "cookie " + value.key() + " · " + value.place();
            default -> value.key();
        };
    }

    private static Value loginRow(String person, Entry entry) {
        String problem = null;
        if (entry.totp()) {
            try {
                Totp.parse(entry.secret());
            } catch (IllegalArgumentException invalid) {
                problem = invalid.getMessage();
            }
        }
        return new Value(new RowId(person, "credential", entry.key(), ""), entry, problem, 64 * 1024);
    }

    private void replaceRows(List<Row> rows) {
        if (model.sameRows(rows)) return;
        Row before = selected();
        int first = list.getFirstVisibleIndex();
        RowId firstId = first < 0 ? null : ((Row) model.get(first)).id();
        int y = scroll.getViewport().getViewPosition().y;
        int offset = first < 0 ? 0 : y - list.getCellBounds(first, first).y;
        model.clear();
        model.addAll(rows);
        if (before != null) {
            int index = indexOf(before.id());
            if (index < 0) index = indexOf(before.parent());
            if (index < 0) index = indexOf(RowId.person(before.id().person()));
            if (index < 0) index = indexOf(companies.get(before.id().person())); // folded with its group
            list.setSelectedIndex(index);
        }
        int newFirst = indexOf(firstId);
        if (newFirst >= 0) y = list.getCellBounds(newFirst, newFirst).y + offset;
        int max = list.getPreferredSize().height - scroll.getViewport().getExtentSize().height;
        scroll.getViewport().setViewPosition(new Point(0, Math.max(0, Math.min(y, max))));
    }

    private Row selected() { return (Row) list.getSelectedValue(); }

    private int indexOf(RowId id) {
        if (id != null) for (int i = 0; i < model.size(); i++) {
            if (((Row) model.get(i)).id().equals(id)) return i;
        }
        return -1;
    }

    private void select(RowId id) {
        int index = indexOf(id);
        if (index < 0) return;
        list.setSelectedIndex(index);
        list.ensureIndexIsVisible(index);
    }

    private void bind(String key, Runnable action) {
        String name = "corestra.credentials." + key;
        list.getInputMap().put(KeyStroke.getKeyStroke(key), name);
        list.getActionMap().put(name, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { action.run(); }
        });
    }

    private void toggleHeading() {
        if (selected() instanceof Heading heading) fold(heading, !heading.folded());
    }

    private void direction(boolean collapse) {
        if (collapse && selected() instanceof Heading heading && heading.folded() && companies.containsKey(heading.id().person())) {
            select(companies.get(heading.id().person())); // already folded: up to its group
        } else if (selected() instanceof Heading heading) fold(heading, collapse);
        else if (collapse && selected() instanceof Value value) select(value.parent());
    }

    private String filterFoldReason() { return filter.filter().isEmpty() ? null : FILTER_FOLD_REASON; }

    private void fold(Heading heading, boolean collapse) {
        RowId id = heading.id();
        if (filterFoldReason() != null || heading.folded() == collapse) {
            select(id);
            return;
        }
        Row before = selected();
        if (collapse && before != null && !before.id().equals(id) && (id.equals(companies.get(before.id().person()))
                || before.id().person().equals(id.person()) && (heading.personHeading() || id.equals(before.parent())))) {
            foldedSelection.put(id, before.id());
        }
        boolean session = !heading.personHeading() && !heading.companyHeading(); // folded unless listed
        String key = id.person() + (session ? SESSION_SUFFIX : "");
        if (collapse != session) folds.add(key); else folds.remove(key);
        saveFolds();
        RowId reopen = collapse ? null : foldedSelection.remove(id);
        select(indexOf(reopen) >= 0 ? reopen : id);
    }

    private void foldAll(boolean collapse) {
        if (filterFoldReason() != null) return;
        Row before = selected();
        if (collapse && before != null) {
            RowId person = companies.getOrDefault(before.id().person(), RowId.person(before.id().person()));
            if (!person.equals(before.id())) foldedSelection.put(person, before.id());
        }
        folds.removeIf(key -> collapse || !key.endsWith(SESSION_SUFFIX));
        if (collapse) folds.addAll(foldKeys);
        saveFolds();
        if (!collapse && before instanceof Heading heading && (heading.personHeading() || heading.companyHeading())) {
            select(foldedSelection.remove(heading.id()));
        }
    }

    private void saveFolds() {
        prefWriter.accept(FOLDS_PREF, String.join("\n", folds));
        refresh();
    }

    private void copySelected() {
        if (selected() instanceof Value value) copy(value);
    }

    private void copy(Value row) {
        if (row.problem() != null) {
            Toast.warn(list, row.problem());
            return;
        }
        long now = clock.getAsLong();
        boolean[] success = {false};
        String feedback = CredentialCopyAction.copy(row.entry(), now, text -> {
            clipboard.accept(text);
            success[0] = true;
        });
        if (!success[0]) {
            Toast.warn(list, feedback);
            return;
        }
        int seconds = row.entry().totp() ? Totp.secondsRemaining(row.entry().secret(), now) : 0;
        String status = seconds > 0 && seconds <= 3 ? "Copied · expires in " + seconds + " s" : "Copied";
        copied.put(row.id(), new Copied(status, now + COPIED_MILLIS, row.entry().secret()));
        Rectangle bounds = list.getCellBounds(list.getSelectedIndex(), list.getSelectedIndex());
        if (bounds != null) list.repaint(bounds);
    }

    private String copyStatus(Value row, long now) {
        Copied mark = copied.get(row.id());
        return mark != null && mark.until() > now && mark.value().equals(row.entry().secret()) ? mark.text() : null;
    }

    private void tick() {
        if (!isShowing()) { ticker.stop(); return; }
        refresh();
        for (int row = list.getFirstVisibleIndex(), last = list.getLastVisibleIndex(); row >= 0 && row <= last; row++) {
            if (model.get(row) instanceof Value value && (value.liveCode() || copied.containsKey(value.id()))) {
                list.repaint(list.getCellBounds(row, row));
            }
        }
        long now = clock.getAsLong();
        copied.values().removeIf(mark -> mark.until() <= now);
    }

    private sealed interface Row permits Heading, Value {
        RowId id();
        String accessibleName();
        RowId parent();
    }

    private record RowId(String person, String group, String key, String place) {
        static RowId person(String id) { return new RowId(id, "person", "", ""); }
        static RowId company(String key) { return new RowId(key, "company", "", ""); }
        static RowId session(String id) { return new RowId(id, "session", "", ""); }
    }

    /** @param tone of the pill that shows {@code fact}; null = plain text. {@code detail} = the fact in full */
    private record Heading(RowId id, String name, String role, boolean enabled, String fact, UiPalette.Tone tone,
                           String detail, String avatar, int count, boolean folded) implements Row {
        boolean companyHeading() { return id.group().equals("company"); }
        boolean personHeading() { return id.group().equals("person"); }
        String suffix() { return (role.isBlank() ? "" : " (" + role + ")") + (enabled ? "" : " (off)"); }
        @Override public String accessibleName() { return companyHeading() ? name : personHeading() ? name + suffix() : TOKENS + " of " + name; }
        @Override public RowId parent() { return companyHeading() ? id : RowId.person(id.person()); }
    }

    private record Value(RowId id, Entry entry, String problem, int previewLimit) implements Row {
        boolean liveCode() { return entry.totp() && problem == null; }
        @Override public String accessibleName() { return entry.key() + " of " + entry.profile(); }
        @Override public RowId parent() {
            return id.group().equals("credential") ? RowId.person(id.person()) : RowId.session(id.person());
        }
        String preview() {
            if (problem != null) return problem;
            String value = entry.secret();
            if (value.length() <= previewLimit) return value;
            int end = Character.isHighSurrogate(value.charAt(previewLimit - 1)) ? previewLimit - 1 : previewLimit;
            return value.substring(0, end) + "… " + value.length() + " characters, Copy takes all";
        }
    }

    private record Copied(String text, long until, String value) { }

    private static final class Rows extends DefaultListModel<Object> {
        void remeasure() { if (!isEmpty()) fireContentsChanged(this, 0, size() - 1); }

        boolean sameRows(List<Row> rows) {
            if (size() != rows.size()) return false;
            for (int i = 0; i < size(); i++) if (!get(i).equals(rows.get(i))) return false;
            return true;
        }
    }

    private final class Renderer extends JPanel implements ListCellRenderer<Object>, PaintedHints.Source {
        private final PaintedHints hints = new PaintedHints();
        private Row row;
        private int index;
        private boolean selected;
        private boolean focused;

        @Override public Component getListCellRendererComponent(JList<?> source, Object value, int index,
                                                                boolean selected, boolean focused) {
            row = (Row) value;
            this.index = index;
            this.selected = selected;
            this.focused = focused;
            setFont(source.getFont());
            getAccessibleContext().setAccessibleName(row.accessibleName());
            String description = switch (row) {
                case Heading heading -> (heading.folded() ? "Collapsed" : "Expanded") + " · " + heading.count()
                        + (heading.companyHeading() ? " people" : " values") + " · " + (heading.tone() == null ? heading.fact() : heading.detail());
                case Value v -> v.problem() != null ? v.problem() : copyStatus(v, clock.getAsLong());
            };
            getAccessibleContext().setAccessibleDescription(description);
            return this;
        }

        @Override public String hintAt(Point point) { return hints.at(this, point, this::paintComponent); }

        @Override public Color getForeground() { return selected ? UiPalette.text() : UiPalette.muted(); }

        @Override public Dimension getPreferredSize() {
            if (row == null) return super.getPreferredSize();
            int width = list.getWidth() > 0 ? list.getWidth() : 36 * getFont().getSize();
            FontMetrics metrics = getFontMetrics(getFont());
            int height = metrics.getHeight() + 2 * pad();
            if (row instanceof Value value) height = Math.max(height, value(null, value, width) + pad());
            if (row instanceof Heading heading) height = Math.max(height, heading(null, heading, width) + pad());
            return new Dimension(width, height);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            UiTheme.smoothText(g);
            g.setColor(selected ? UiPalette.selectionBackground() : row instanceof Heading ? UiPalette.panel() : UiPalette.surface());
            g.fillRect(0, 0, getWidth(), getHeight());
            if (row instanceof Heading heading) {
                if (heading.personHeading() || heading.companyHeading()) { // lines as around the groups of Auth Profiles
                    g.setColor(UiPalette.line());
                    if (index > 0) g.drawLine(0, 0, getWidth(), 0);
                    if (!heading.folded()) g.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
                }
                heading(g, heading, getWidth());
            }
            if (row instanceof Value value) value(g, value, getWidth());
            if (focused) FocusRing.paint(g, 1, 1, getWidth() - 2, getHeight() - 2, pad());
            g.dispose();
        }

        private int pad() { return Math.max(4, Math.round(getFont().getSize2D() * 6 / 13)); }
        private int avatarSize() { return Math.round(getFont().getSize2D() * 24 / 13); }
        private Font small() { return getFont().deriveFont(Math.max(11f, getFont().getSize2D() - 1)); }

        private int heading(Graphics2D g, Heading heading, int width) {
            int x = heading.companyHeading() ? pad() : heading.personHeading() ? pad() * 2 : pad() * 3;
            int center = getHeight() / 2;
            int chevronSize = Math.max(6, pad());
            if (g != null) new Chevron(heading.folded(), chevronSize).paintIcon(this, g, x, center - chevronSize / 2);
            x += chevronSize + pad();
            if (heading.personHeading()) {
                if (g != null) ActorAvatar.person(heading.avatar(), heading.role().isBlank() ? heading.avatar() : heading.role(), avatarSize())
                        .paintIcon(this, g, x, center - avatarSize() / 2);
                x += avatarSize() + pad();
            }
            int right = width - pad() - RowMore.ROOM;
            Font small = small();
            FontMetrics secondary = getFontMetrics(small);
            int pillRoom = heading.tone() == null ? 0 : secondary.getHeight() + 18; // as the pills of Auth Profiles
            int factWidth = Math.min(Math.max(1, (right - x) / 2), secondary.stringWidth(heading.fact()) + pillRoom);
            int titleWidth = right - x - factWidth - pad();
            Font bold = getFont().deriveFont(Font.BOLD);
            FontMetrics titleMetrics = getFontMetrics(bold);
            String title = heading.personHeading() || heading.companyHeading() ? heading.name() : TOKENS;
            String detail = heading.suffix() + " · " + heading.count();
            int titlePixels = titleMetrics.stringWidth(title);
            int bottom;
            if (titlePixels + secondary.stringWidth(detail) <= titleWidth && title.lines().count() <= 1 && detail.lines().count() <= 1) {
                int baseline = pad() + titleMetrics.getAscent();
                if (g != null) {
                    draw(g, title, bold, UiPalette.text(), x, baseline);
                    draw(g, detail, small, getForeground(), x + titlePixels, baseline);
                }
                bottom = pad() + titleMetrics.getHeight();
            } else {
                bottom = wrapped(g, title, bold, UiPalette.text(), x, pad(), titleWidth, false);
                bottom = wrapped(g, detail.stripLeading(), small, getForeground(), x, bottom, titleWidth, false);
            }
            int factX = right - factWidth + (RowMore.covers(list, index) ? 0 : RowMore.ROOM);
            if (heading.tone() == null) {
                bottom = Math.max(bottom, wrapped(g, heading.fact(), small, getForeground(), factX, pad(), factWidth, true));
            } else if (g != null) {
                int pillHeight = secondary.getHeight() + 4;
                g.setFont(small);
                StatusPill.paint(g, heading.fact(), heading.tone(), factX, center - pillHeight / 2, factWidth, pillHeight, 1f);
                if (!heading.fact().equals(heading.detail())) {
                    hints.add(factX, center - pillHeight / 2, factWidth, pillHeight, heading.detail());
                }
            }
            return heading.personHeading() ? Math.max(bottom, avatarSize()) : bottom;
        }

        private int value(Graphics2D g, Value value, int width) {
            int pad = pad();
            Font body = getFont();
            FontMetrics text = getFontMetrics(body);
            int left = pad * (value.parent().group().equals("person") ? 3 : 4);
            int keyWidth = Math.min(Math.round(body.getSize2D() * 128 / 13), Math.max(1, width / 4));
            int start = left + keyWidth + pad;
            FontMetrics secondary = getFontMetrics(small());
            int right = width - pad - RowMore.ROOM;
            int copyRoom = secondary.stringWidth("Copied") + pad;
            int codeRoom = text.stringWidth("0000 0000") + pad;
            boolean secondLine = value.liveCode() && right - start - codeRoom < secondary.stringWidth("Copied · expires in 3 s");
            int smallTop = pad + text.getAscent() - secondary.getAscent(); // key, value and fact share a baseline
            int bottom = wrapped(g, value.entry().key(), body, getForeground(), left, pad, keyWidth, false);
            if (value.liveCode()) {
                bottom = Math.max(bottom, pad + text.getHeight());
            } else {
                Color ink = value.problem() != null && !selected ? UiPalette.Tone.WARN.foreground() : UiPalette.text();
                bottom = Math.max(bottom, wrapped(g, value.preview(), body, ink,
                        start, pad, right - start - copyRoom, false));
            }
            if (g != null) {
                long now = clock.getAsLong();
                String fact = copyStatus(value, now);
                boolean showingCopy = fact != null;
                Color ink = getForeground();
                if (value.liveCode()) {
                    int seconds = Totp.secondsRemaining(value.entry().secret(), now);
                    String code = CredentialCopyAction.spaced(Totp.code(value.entry().secret(), now));
                    draw(g, code, body, UiPalette.text(), start, pad + text.getAscent());
                    if (fact == null) fact = seconds + " s";
                    if (!selected && seconds <= 3) ink = UiPalette.Tone.WARN.foreground();
                }
                if (fact != null) {
                    if (!RowMore.covers(list, index)) right += RowMore.ROOM;
                    int top = secondLine && showingCopy ? bottom : smallTop;
                    draw(g, fact, small(), ink, right - secondary.stringWidth(fact), top + secondary.getAscent());
                }
            }
            return secondLine ? bottom + secondary.getHeight() : bottom;
        }

        private int wrapped(Graphics2D g, String text, Font font, Color ink, int x, int top, int width, boolean rightAligned) {
            FontMetrics metrics = getFontMetrics(font);
            if (g != null) g.setColor(ink);
            for (String paragraph : text.split("\\R", -1)) {
                int pixels = metrics.stringWidth(paragraph);
                if (pixels <= width || paragraph.isEmpty()) {
                    if (g != null) draw(g, paragraph, font, ink, rightAligned ? x + width - pixels : x, top + metrics.getAscent());
                    top += metrics.getHeight();
                    continue;
                }
                AttributedString styled = new AttributedString(paragraph);
                styled.addAttribute(TextAttribute.FONT, font);
                LineBreakMeasurer lines = new LineBreakMeasurer(styled.getIterator(), metrics.getFontRenderContext());
                while (lines.getPosition() < paragraph.length()) {
                    var line = lines.nextLayout(Math.max(1, width));
                    if (g != null) line.draw(g, rightAligned ? x + Math.max(0, width - line.getAdvance()) : x, top + metrics.getAscent());
                    top += metrics.getHeight();
                }
            }
            return top;
        }

        private void draw(Graphics2D g, String text, Font font, Color ink, int x, int baseline) {
            g.setColor(ink);
            g.setFont(font);
            g.drawString(text, x, baseline);
        }
    }
}
