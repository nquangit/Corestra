package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.integration.ProfileVariableFill;
import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.AuthChangeCause;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionAuthenticationResult;
import dev.nquangit.corestra.session.SessionHealth;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileChangeEvent;
import dev.nquangit.corestra.session.StateSnapshot;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.EmptyStateCard;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.ThemeBorder;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.HierarchyEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The global "Sessions" rail view: quick switches over Session Handler, which stays the place to edit profiles. Top: the
 * project switch that pauses everything Session Handler does on live Burp traffic. Then one row per profile in match
 * order: enabled box, name, state pill, provider and last change, a bind selector, Run Auth ▾ and Open.
 */
public final class SessionQuickPanel extends JPanel implements AutoCloseable {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    /** A row's state pill. */
    record Status(String text, UiPalette.Tone tone) { }

    private final SessionManager sessions;
    private final ProjectSettingsRepository settings;
    private final Consumer<String> openProfile;
    private final JCheckBox liveSwitch = new dev.nquangit.corestra.ui.component.SwitchBox("Live session handling");
    private final JLabel liveNote = new JLabel();
    private final JPanel rows = new JPanel();
    final FilterField filter = new FilterField("Filter sessions", this, text -> refresh());
    private final JPanel filterRow = new JPanel(new BorderLayout());
    private final Map<String, Row> rowsById = new LinkedHashMap<>();
    private final Consumer<SessionProfileChangeEvent> listener = event -> scheduleRefresh();
    private final Timer refreshSoon = new Timer(250, event -> refreshIfIdle());
    private final Timer clock = new Timer(30_000, event -> refreshIfIdle());
    final JCheckBox variableSwitch = new dev.nquangit.corestra.ui.component.SwitchBox("Variables in Proxy");
    final JLabel variableNote = new JLabel();
    private Runnable variablesChanged = () -> { };
    private final JButton variableSettings = StyledButton.ghost("Settings…");
    final JPanel unfilledBar = new JPanel(new BorderLayout(8, 0));
    final JLabel unfilledText = new JLabel();
    final JButton unfilledOn = StyledButton.neutral("Turn on");
    private ProfileVariableFill variableFill;
    private JScrollPane scroll;
    private Consumer<String> alertListener;
    private JPanel liveBar;
    private dev.nquangit.corestra.ui.component.SegmentedControl<String> pages;
    private JPanel cards;
    private final List<AutoCloseable> closeables = new ArrayList<>();
    private java.util.function.BiConsumer<Component, String> liveTraffic;

    /**
     * @param openProfile selects the root Session Handler tab and the profile with this id
     */
    public SessionQuickPanel(SessionManager sessions, ProjectSettingsRepository settings, Consumer<String> openProfile) {
        super(new BorderLayout());
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.openProfile = Objects.requireNonNull(openProfile, "openProfile");
        refreshSoon.setRepeats(false);
        JPanel bars = new JPanel(new BorderLayout());
        bars.add(buildLiveBar(), BorderLayout.NORTH);
        bars.add(buildVariableBar(), BorderLayout.CENTER);
        add(bars, BorderLayout.NORTH);
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        // Rows stay at the top instead of stretching, and always fit the width: long texts shrink, never the switch.
        JPanel top = new dev.nquangit.corestra.ui.component.WidthTrackingPanel(new BorderLayout());
        top.add(rows, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(top);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) { fitRows(); }
        });
        this.scroll = scroll;
        filterRow.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 6));
        filterRow.add(filter, BorderLayout.WEST);
        JPanel list = new JPanel(new BorderLayout());
        list.add(filterRow, BorderLayout.NORTH);
        list.add(scroll, BorderLayout.CENTER);
        add(list, BorderLayout.CENTER);
        sessions.addProfileChangeListener(listener);
        // "12 min left" only needs a tick while someone can see it.
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) { refresh(); clock.start(); } else clock.stop();
        });
        refresh();
    }

    /**
     * Called with the rail note (live handling paused, sessions failing to log in) or null without one, on every refresh
     * and once now.
     */
    public void setAlertListener(Consumer<String> listener) {
        alertListener = Objects.requireNonNull(listener, "listener");
        refresh();
    }

    /** The rail note: paused live handling first, then sessions whose automatic login fails; null when all is well. */
    static String alertNote(boolean live, int failing, int paused) {
        if (!live) return "live session handling paused";
        if (paused > 0) return paused + (paused == 1 ? " session paused" : " sessions paused") + " after failed logins";
        if (failing > 0) return failing + (failing == 1 ? " session" : " sessions") + " failing to log in";
        return null;
    }

    /** The pill of a profile whose automatic login fails: retry countdown, or paused. */
    static Status healthStatus(SessionHealth.Status health, long now) {
        return new Status(health.label(now), health.paused() ? UiPalette.Tone.BAD : UiPalette.Tone.WARN);
    }

    /** Adds "Live traffic…" to linked rows: {@code action} gets the button and the Auth Profile id. */
    public void setLiveTrafficAction(java.util.function.BiConsumer<Component, String> action) {
        liveTraffic = action;
        refresh();
    }

    /**
     * Adds a page beside the profile rows; the switch in the top bar (Sessions | {@code name} | …) shows one of them.
     * Closed with this panel when it is {@link AutoCloseable}.
     */
    public void addPage(String name, String tooltip, JComponent view) {
        if (pages == null) {
            Component profiles = ((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.CENTER);
            cards = new JPanel(new CardLayout());
            cards.add(profiles, "Sessions");
            add(cards, BorderLayout.CENTER);
            pages = new dev.nquangit.corestra.ui.component.SegmentedControl<String>()
                    .addSegment("Sessions", "Sessions", "Session profiles: switch, bind, authenticate");
            pages.setSelected("Sessions");
            pages.addChangeListener(page -> ((CardLayout) cards.getLayout()).show(cards, page));
            liveBar.add(pages);
        }
        cards.add(view, name);
        pages.addSegment(name, name, tooltip);
        if (view instanceof AutoCloseable closeable) closeables.add(closeable);
        revalidate();
    }

    @Override
    public void close() {
        sessions.removeProfileChangeListener(listener);
        refreshSoon.stop();
        clock.stop();
        for (AutoCloseable page : closeables) {
            try { page.close(); } catch (Exception ignored) { /* nothing to release beyond listeners */ }
        }
    }

    private JComponent buildLiveBar() {
        liveSwitch.setFont(liveSwitch.getFont().deriveFont(Font.BOLD));
        liveSwitch.setToolTipText(Tooltips.text("Off pauses what Session Handler does on live Burp traffic: injection, "
                + "live extraction, re-login and resend, and Burp session rules. Flowise, Manual Testing and Access "
                + "Testing sends are not affected. Saved with the project."));
        liveSwitch.addActionListener(event -> setLive(liveSwitch.isSelected()));
        liveNote.setForeground(UiPalette.muted());
        JPanel bar = liveBar = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(FlowLayout.LEFT, 8, 4));
        bar.add(liveSwitch);
        bar.add(liveNote);
        bar.setBorder(ThemeBorder.hairline(0, 0, 1, 0));
        return bar;
    }

    /** "Variables in Proxy": the quick switch of Project > Variables. */
    private JComponent buildVariableBar() {
        variableSwitch.setToolTipText(Tooltips.text("Renders {{credentials.…}}, {{auth.…}}, {{profile.<name>.…}} … in Proxy requests to the allowed hosts; Settings… picks which. "
                + "Repeater, Intruder, Flowise and Manual Testing do not need this switch."));
        variableSwitch.addActionListener(event -> setProxyVariables(variableSwitch.isSelected()));
        variableNote.setForeground(UiPalette.muted());
        variableNote.setMinimumSize(new Dimension(0, 0));
        variableSettings.setVisible(false);
        JPanel line = new JPanel(new BorderLayout(8, 0));
        line.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 6));
        line.add(variableSwitch, BorderLayout.WEST);
        line.add(variableNote, BorderLayout.CENTER);
        line.add(variableSettings, BorderLayout.EAST);
        unfilledText.setMinimumSize(new Dimension(0, 0));
        unfilledOn.addActionListener(event -> setProxyVariables(true));
        unfilledBar.setBackground(UiPalette.Tone.INFO.background());
        unfilledBar.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 6));
        unfilledBar.add(unfilledText, BorderLayout.CENTER);
        JPanel turnOn = new JPanel(new java.awt.GridBagLayout()); // keeps the button's own height
        turnOn.setOpaque(false);
        turnOn.add(unfilledOn);
        unfilledBar.add(turnOn, BorderLayout.EAST);
        unfilledBar.setVisible(false);
        JPanel bar = new JPanel(new BorderLayout());
        bar.add(line, BorderLayout.NORTH);
        bar.add(unfilledBar, BorderLayout.CENTER);
        bar.setBorder(ThemeBorder.hairline(0, 0, 1, 0));
        return bar;
    }

    /**
     * Connects the Proxy notice ("Proxy saw {{…}} …") and the "Settings…" link of the variable switch; {@code changed} runs
     * after the switch saved, so that an open settings page never writes the old value back.
     */
    public void setProfileVariables(ProfileVariableFill fill, Runnable openSettings, Runnable changed) {
        variablesChanged = Objects.requireNonNull(changed, "changed");
        variableFill = Objects.requireNonNull(fill, "fill");
        for (var old : variableSettings.getActionListeners()) variableSettings.removeActionListener(old);
        variableSettings.addActionListener(event -> openSettings.run());
        variableSettings.setVisible(true);
        fill.setUnfilledListener(this::scheduleRefresh);
        refresh();
    }

    private void setProxyVariables(boolean on) {
        ProfileVariableConfig config = settings.load().profileVariables();
        if (config.proxy() != on) {
            settings.save(settings.load().withProfileVariables(config.withProxy(on)));
            CorestraLog.info(CorestraLog.Area.SESSION, "Sessions", on ? "Variables in Proxy switched on for "
                    + config.proxyText() : "Variables in Proxy switched off", "");
            variablesChanged.run();
        }
        refresh();
    }

    private void refreshVariables(boolean live) {
        ProfileVariableConfig config = settings.load().profileVariables();
        variableSwitch.setSelected(config.proxy());
        String state = !config.proxy() ? "off" : !live ? "paused with live session handling" : "on for " + config.proxyText();
        variableNote.setText(state);
        variableNote.setToolTipText(Tooltips.text(state));
        ProfileVariableFill.Unfilled unfilled = variableFill == null || !live ? null : variableFill.lastUnfilled();
        unfilledBar.setVisible(unfilled != null);
        if (unfilled == null) return;
        String text = "Proxy saw " + unfilled.placeholder() + " to " + unfilled.host() + " and left it as is: " + unfilled.reason();
        unfilledText.setText(text);
        unfilledText.setToolTipText(Tooltips.text(text));
        unfilledOn.setVisible(!config.proxy());
    }

    private void setLive(boolean on) {
        if (settings.load().liveSessions() == on) return;
        settings.save(settings.load().withLiveSessions(on));
        CorestraLog.info(CorestraLog.Area.SESSION, "Sessions", on ? "Live session handling resumed"
                : "Live session handling paused", on ? "" : "Live Burp traffic passes through without session "
                + "injection, extraction, re-login or session rules until resumed.");
        refresh();
    }

    /** Coalesces state events from live traffic; start() keeps a running wait, so steady events cannot put it off. */
    private void scheduleRefresh() {
        if (SwingUtilities.isEventDispatchThread()) refreshSoon.start();
        else SwingUtilities.invokeLater(refreshSoon::start);
    }

    /** Hidden: only the rail note, the rows are rebuilt when shown. A row in use is not taken away by a rebuild. */
    private void refreshIfIdle() {
        if (!isShowing()) updateAlert(settings.load().liveSessions(), sessions.listedProfiles());
        else if (rowsById.values().stream().anyMatch(Row::inUse)) refreshSoon.start();
        else refresh();
    }

    /** Rebuilds the pause bar and every row from the stored profiles. */
    public void refresh() {
        boolean live = settings.load().liveSessions();
        liveSwitch.setSelected(live);
        liveNote.setText(live ? "on" : "paused: live traffic passes through untouched");
        liveNote.setForeground(live ? UiPalette.muted() : UiPalette.Tone.WARN.foreground());
        refreshVariables(live);
        String focused = strips().filter(Component::isFocusOwner).map(strip -> strip.heading().key()).findFirst().orElse(null);
        long run = strips().takeWhile(strip -> !strip.isFocusOwner()).filter(strip -> strip.heading().key().equals(focused)).count(); // a group may have several
        int shown = 0;
        rows.removeAll();
        rowsById.clear();
        List<SessionProfile> profiles = sessions.listedProfiles();
        filterRow.setVisible(profiles.size() >= FilterField.FROM || !filter.filter().isEmpty());
        clock.setDelay(updateAlert(live, profiles) ? 5_000 : 30_000); // keeps "retry in 27 s" close to true
        if (profiles.isEmpty()) {
            JButton open = StyledButton.primary("Open Session Handler");
            open.addActionListener(event -> openProfile.accept(""));
            rows.add(EmptyStateCard.create("No session profiles",
                    "Session profiles inject and refresh sessions on live Burp traffic. Create one in Session Handler.", open));
        } else {
            long now = System.currentTimeMillis();
            sessions.requestedWhileOff().forEach((id, value) -> profiles.stream().filter(p -> p.id().equals(id))
                    .findFirst().ifPresent(profile -> rows.add(enableOffer(profile, value))));
            List<SessionProfile> matching = profiles.stream().filter(profile -> (sessions.groupOf(profile) + " " + profile.name())
                    .toLowerCase(java.util.Locale.ROOT).contains(filter.filter())).toList();
            shown = matching.size();
            for (Object item : groups.rows(matching, sessions::groupOf, "", !filter.filter().isEmpty())) {
                if (item instanceof SessionGroups.Heading heading) {
                    rows.add(new GroupStrip(heading));
                    continue;
                }
                SessionProfile profile = (SessionProfile) item;
                Row row = new Row(profile, now);
                rowsById.put(profile.id(), row);
                rows.add(row);
            }
            filter.setCount(shown, profiles.size());
            if (shown == 0) rows.add(new JLabel("No session matches the filter."));
        }
        fitRows();
        rows.revalidate();
        rows.repaint();
        strips().filter(strip -> strip.heading().key().equals(focused)).skip(run).findFirst().ifPresent(Component::requestFocusInWindow);
    }

    private java.util.stream.Stream<GroupStrip> strips() {
        return java.util.Arrays.stream(rows.getComponents()).filter(GroupStrip.class::isInstance).map(GroupStrip.class::cast);
    }

    private final SessionGroups groups = new SessionGroups("corestra.sessions.collapsed");

    /** Reads and then keeps the folded groups in the user's preferences. */
    public void usePreferences(java.util.function.Function<String, String> reader, java.util.function.BiConsumer<String, String> writer) {
        groups.usePreferences(reader, writer);
        refresh();
    }

    private void fold(SessionGroups.Heading heading, boolean fold) {
        if (!filter.filter().isEmpty()) {
            Toast.show(this, "Every match is shown while the filter is on; clear it to fold groups.");
            return;
        }
        groups.fold(heading.group(), fold);
        refresh();
    }

    private void foldAll(boolean fold) {
        groups.foldAll(!fold ? List.of() : strips().map(strip -> strip.heading().group()).toList());
        refresh();
    }

    /** A group heading between the rows; a click, Space or Enter folds or unfolds, ← folds, → unfolds. */
    private final class GroupStrip extends SessionGroups.Strip {
        GroupStrip(SessionGroups.Heading heading) {
            super(sessions);
            show(heading, SessionQuickPanel.this.getFont(), 0);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            javax.swing.ToolTipManager.sharedInstance().registerComponent(this);
            setFocusable(true);
            setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            for (String key : List.of("SPACE", "ENTER", "LEFT", "RIGHT")) {
                on(key, () -> { if (!key.equals(heading.folded() ? "LEFT" : "RIGHT")) fold(heading, !heading.folded()); });
            }
            for (String key : List.of("shift F10", "CONTEXT_MENU")) on(key, () -> showMenu(16, getHeight()));
            addFocusListener(new java.awt.event.FocusListener() {
                @Override public void focusGained(java.awt.event.FocusEvent event) {
                    if (event.getCause().name().startsWith("TRAVERSAL")) scrollRectToVisible(new java.awt.Rectangle(getSize())); // not when a refresh gives it back
                    repaint();
                }
                @Override public void focusLost(java.awt.event.FocusEvent event) { repaint(); }
            });
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mousePressed(java.awt.event.MouseEvent event) {
                    if (event.isPopupTrigger()) showMenu(event.getX(), event.getY());
                    else if (javax.swing.SwingUtilities.isLeftMouseButton(event)) fold(heading, !heading.folded());
                }
                @Override public void mouseReleased(java.awt.event.MouseEvent event) {
                    if (event.isPopupTrigger()) showMenu(event.getX(), event.getY());
                }
            });
        }

        private void on(String key, Runnable action) {
            getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(key), key);
            getActionMap().put(key, new javax.swing.AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent event) { action.run(); }
            });
        }

        private void showMenu(int x, int y) {
            if (!filter.filter().isEmpty()) return; // a filter leaves folds and order as they are
            SessionGroups.menu(heading(), () -> { if (SessionGroups.bringTogether(this, sessions, heading().group())) refresh(); },
                    () -> foldAll(true), () -> foldAll(false)).show(this, x, y);
        }

        @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
    }

    /** Sends the rail note; true while a session fails to log in. */
    private boolean updateAlert(boolean live, List<SessionProfile> profiles) {
        List<SessionHealth.Status> failing = profiles.stream().filter(sessions::effectivelyEnabled)
                .flatMap(profile -> sessions.health(profile.id()).stream()).toList();
        if (alertListener != null) {
            alertListener.accept(alertNote(live, failing.size(), (int) failing.stream().filter(SessionHealth.Status::paused).count()));
        }
        return !failing.isEmpty();
    }

    private void fitRows() {
        int width = scroll == null ? 0 : scroll.getViewport().getWidth();
        if (width > 0) rowsById.values().forEach(row -> row.fit(width));
    }

    /** "Enable Bob's session?": requests named a profile that is off; Corestra stopped them instead of sending. */
    private JComponent enableOffer(SessionProfile profile, String headerValue) {
        JPanel offer = new JPanel(new BorderLayout(6, 0));
        offer.setAlignmentX(Component.LEFT_ALIGNMENT);
        offer.setBackground(UiPalette.Tone.WARN.background());
        offer.setBorder(BorderFactory.createCompoundBorder(ThemeBorder.hairline(0, 0, 1, 0),
                BorderFactory.createEmptyBorder(6, 8, 6, 6)));
        JLabel text = new JLabel(ChooserPopup.clip("Enable " + profile.name() + "'s session? Requests with "
                + SessionManager.ACTOR_HEADER + ": " + headerValue + " are stopped while it is off.", 110));
        text.setToolTipText(Tooltips.text("Corestra stopped those requests (live ones got a 503) instead of sending them as"
                + " another user. Enable turns the Session profile on; the next request logs in if needed."));
        offer.add(text, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.setOpaque(false);
        JButton enable = StyledButton.neutral("Enable"); // several offers can show at once
        enable.setName("enable-offer:" + profile.id());
        enable.addActionListener(event -> {
            sessions.profiles().stream().filter(p -> p.id().equals(profile.id())).findFirst()
                    .ifPresent(current -> sessions.saveProfile(current.withEnabled(true)));
            Toast.success(this, profile.name() + "'s session is on");
            refresh();
        });
        JButton dismiss = StyledButton.ghost("Dismiss");
        dismiss.addActionListener(event -> {
            sessions.dismissRequestedWhileOff(profile.id());
            refresh();
        });
        buttons.add(enable);
        buttons.add(dismiss);
        offer.add(buttons, BorderLayout.EAST);
        offer.setMaximumSize(new Dimension(Integer.MAX_VALUE, offer.getPreferredSize().height));
        return offer;
    }

    /** The stored expiry passed, but no flow logs the user in and nothing says the session ended. */
    static final Status STILL_SENT = new Status("expiry passed · still sent", UiPalette.Tone.WARN);

    static final Status NO_EXPIRY = new Status("valid · no expiry", UiPalette.Tone.OK);

    /** The linked Auth Profile or its Auth Provider is off or archived: its requests are stopped, whatever is stored. */
    static final Status USER_OFF = new Status("user or provider off", UiPalette.Tone.MUTED);

    /** Pasted or taken after a JWT in it had ended: sent on purpose, but not known to be valid. */
    static final Status JWT_ENDED = new Status("JWT ended · still sent", UiPalette.Tone.WARN);

    /** The one pill every session list shows: what happens to the profile's requests first, then its stored state. */
    static Status status(SessionManager sessions, SessionProfile profile, long now) {
        boolean on = sessions.effectivelyEnabled(profile);
        Status status = status(profile, on, sessions.stateSnapshot(profile.id()), now);
        if (profile.idleLinked() || !on) return status;
        Optional<SessionProfile> target = sessions.boundTarget(profile.id());
        if (target.isPresent()) return status(sessions, target.get(), now); // its requests are sent as the target (one hop)
        if (!sessions.offProblem(profile).isEmpty()) return USER_OFF;
        Optional<SessionHealth.Status> health = sessions.health(profile.id());
        if (health.isPresent()) return healthStatus(health.get(), now);
        if (status.tone() == UiPalette.Tone.MUTED) return status;
        if (status.text().equals("expired")) return sessions.sentPastExpiry(profile) ? STILL_SENT : status;
        return sessions.endedJwtNote(profile).isPresent() ? JWT_ENDED : status;
    }

    /** The pill text and tone for one profile. */
    static Status status(SessionProfile profile, boolean effectivelyEnabled, Optional<StateSnapshot> state, long now) {
        if (profile.idleLinked()) return new Status("no user", UiPalette.Tone.MUTED);
        if (!effectivelyEnabled) return new Status("disabled", UiPalette.Tone.MUTED);
        StateSnapshot snapshot = state.orElse(null);
        if (snapshot == null || (snapshot.updatedAt() <= 0L && snapshot.entries().isEmpty())) {
            return new Status("not authenticated", UiPalette.Tone.MUTED);
        }
        long expiresAt = snapshot.expiresAt();
        if (expiresAt == 0L) return NO_EXPIRY;
        if (expiresAt <= now) return new Status("expired", UiPalette.Tone.BAD);
        return new Status(dev.nquangit.corestra.ui.access.ProfileRowRenderer.span(expiresAt - now) + " left",
                expiresAt - now < 60_000L ? UiPalette.Tone.WARN : UiPalette.Tone.OK);
    }

    /** "Auth Provider · 14:01 re-login after 401 (L-12)" or "Standalone · …". */
    static String detail(String providerName, boolean linked, Optional<AuthChangeCause> change) {
        String source = linked ? (providerName.isBlank() ? "Linked" : providerName) : "Standalone";
        return change.map(cause -> source + " · " + TIME.format(Instant.ofEpochMilli(cause.atEpochMillis())
                .atZone(ZoneId.systemDefault())) + " " + cause.describe()).orElse(source);
    }

    // --- test seams ---

    List<String> rowNames() {
        return rowsById.values().stream().map(row -> row.name.getText()).toList();
    }

    JCheckBox enabledBox(String profileId) {
        return rowsById.get(profileId).enabled;
    }

    JComboBox<SessionBinds.Choice> bindCombo(String profileId) {
        return rowsById.get(profileId).bind;
    }

    StatusPill pill(String profileId) {
        return rowsById.get(profileId).pill;
    }

    JLabel detailLabel(String profileId) {
        return rowsById.get(profileId).detail;
    }

    JCheckBox liveSwitch() {
        return liveSwitch;
    }

    /** The Enable button of the "Enable X's session?" offer, or null without one. */
    JButton enableOfferButton(String profileId) {
        for (Component offer : rows.getComponents()) {
            if (!(offer instanceof JPanel panel) || panel instanceof Row) continue;
            for (Component part : panel.getComponents()) {
                if (part instanceof JPanel buttons) {
                    for (Component button : buttons.getComponents()) {
                        if (("enable-offer:" + profileId).equals(button.getName())) return (JButton) button;
                    }
                }
            }
        }
        return null;
    }

    /** One profile. */
    private final class Row extends JPanel {
        /** Room the avatar, name, pill and detail keep before the actions move below them. */
        private static final int TEXT_WIDTH = 340;
        private static final int BIND_WIDTH = 220;
        final SessionProfile profile;
        final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox();
        final JLabel name = new JLabel();
        final StatusPill pill;
        final JComboBox<SessionBinds.Choice> bind = new JComboBox<>();
        /** Bind, Auth, Open…: beside the text, or on their own line below it when the view is narrow. */
        private final JPanel actions = line();
        /** What stays at the right edge at every width: Retry now and the switch. */
        private final JPanel edge = line();
        private final JLabel detail;
        private boolean updating;
        private boolean narrow;
        private JButton retry;

        Row(SessionProfile profile, long now) {
            super(new BorderLayout(6, 0));
            this.profile = profile;
            setBorder(BorderFactory.createCompoundBorder(ThemeBorder.hairline(0, 0, 1, 0),
                    BorderFactory.createEmptyBorder(6, 6, 6, 6)));
            setAlignmentX(Component.LEFT_ALIGNMENT);

            enabled.setSelected(profile.enabled());
            enabled.setToolTipText(profile.enabled() ? "On — click to turn off" : "Off — click to turn on");
            enabled.addActionListener(event -> toggleEnabled());
            int fh = getFontMetrics(getFont()).getHeight();
            ActorAvatar avatar = SessionHandlerPanel.avatarOf(sessions, profile, Math.round(fh * 1.9f));
            if (!sessions.effectivelyEnabled(profile) && !profile.idleLinked()) avatar = avatar.dimmed();
            JLabel avatarLabel = new JLabel(avatar);
            avatarLabel.setVerticalAlignment(JLabel.TOP);
            add(avatarLabel, BorderLayout.WEST);

            Status status = status(sessions, profile, now);
            Optional<SessionHealth.Status> health = status != USER_OFF && sessions.effectivelyEnabled(profile)
                    && sessions.boundTarget(profile.id()).isEmpty() // the target's own row has Retry now
                    ? sessions.health(profile.id()) : Optional.empty();
            pill = new StatusPill(status.text(), status.tone());
            health.ifPresent(h -> pill.setToolTipText(Tooltips.text("Last problem: " + h.lastProblem())));
            pill.setMinimumSize(pill.getPreferredSize());
            name.setText(profile.name()); // pill and ⇄ combo already show "no user" and the bind
            name.setFont(name.getFont().deriveFont(Font.BOLD));
            if (!profile.enabled()) name.setForeground(UiPalette.muted());
            name.setMinimumSize(new Dimension(0, name.getPreferredSize().height)); // a long name gives way to the pill
            name.setToolTipText(Tooltips.text(profile.name()));
            JPanel first = line();
            first.add(name);
            first.add(pill);
            String detailText = detail(sessions.linkedAuthProviderName(profile.linkedAuthProfileId()), profile.linkedMode(),
                    sessions.lastAuthChange(profile.id()));
            JLabel second = detail = new JLabel(ChooserPopup.clip(detailText, 90)); // the label cuts it further to fit
            second.setToolTipText(Tooltips.text(detailText));
            second.setForeground(UiPalette.muted());
            second.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
            JPanel text = new JPanel(new BorderLayout());
            text.setOpaque(false);
            text.add(first, BorderLayout.NORTH);
            text.add(second, BorderLayout.CENTER);
            add(text, BorderLayout.CENTER);

            addBind(actions);
            if (health.isPresent()) {
                retry = StyledButton.neutral("Retry now");
                retry.setToolTipText("Clear the backoff and log in now");
                retry.addActionListener(event -> retryNow());
                edge.add(retry);
            }
            JButton auth = StyledButton.neutral("▶ Auth ▾");
            auth.setToolTipText("Run one auth action now (Run Auth Now ▾ in Session Handler)");
            auth.addActionListener(event -> SessionActionMenu.popup(sessions.actionProblems(profile.id()), this::run)
                    .show(auth, 0, auth.getHeight()));
            actions.add(auth);
            JButton open = StyledButton.ghost("Open");
            open.setToolTipText("Open in Session Handler");
            open.addActionListener(event -> openProfile.accept(profile.id()));
            actions.add(open);
            if (liveTraffic != null && profile.usesLinkedAuthProfile()) {
                JButton live = StyledButton.ghost("Live traffic…");
                live.setToolTipText("Use for live traffic: enable, choose which requests get this session, test one");
                live.addActionListener(event -> liveTraffic.accept(live, profile.linkedAuthProfileId()));
                actions.add(live);
            }
            edge.add(enabled); // the switch sits at the right edge, as on the Authentication cards
            JPanel right = new JPanel(new BorderLayout(4, 0));
            right.setOpaque(false);
            right.add(actions, BorderLayout.CENTER);
            right.add(edge, BorderLayout.EAST);
            add(right, BorderLayout.EAST);
        }

        /** Whether a rebuild now would close an open combo or swallow a click in progress. */
        boolean inUse() {
            return bind.isPopupVisible() || java.util.stream.Stream.of(actions, edge).flatMap(line -> java.util.Arrays.stream(line.getComponents()))
                    .anyMatch(child -> child instanceof javax.swing.AbstractButton button && button.getModel().isPressed());
        }

        /** Children in one line that shrink to their minimum sizes instead of running over the edge. */
        private static JPanel line() {
            JPanel line = new JPanel() {
                @Override
                public Component add(Component child) {
                    if (getComponentCount() > 0) super.add(javax.swing.Box.createHorizontalStrut(4));
                    return super.add(child);
                }
            };
            line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
            line.setOpaque(false);
            return line;
        }

        /** Moves the actions below the text when {@code width} leaves the text less than {@link #TEXT_WIDTH}. */
        void fit(int width) {
            boolean below = width - actions.getPreferredSize().width - edge.getPreferredSize().width < TEXT_WIDTH;
            if (below == narrow) return;
            narrow = below;
            if (below) add(actions, BorderLayout.SOUTH);
            else ((JPanel) edge.getParent()).add(actions, BorderLayout.CENTER);
            revalidate();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        private void addBind(JPanel actions) {
            List<String> users = sessions.bindings().entrySet().stream().filter(e -> e.getValue().equals(profile.id()))
                    .map(e -> sessions.profiles().stream().filter(p -> p.id().equals(e.getKey()))
                            .map(SessionProfile::name).findFirst().orElse("(missing)")).sorted().toList();
            if (!users.isEmpty()) { // a bind target: its sources send with this session
                JLabel used = new JLabel("⇄ used by " + ChooserPopup.clip(String.join(", ", users), 30));
                used.setToolTipText(Tooltips.text(String.join(", ", users) + " send their requests with this session. "
                        + "Release them in Session Handler or from their own row."));
                used.setMinimumSize(new Dimension(0, used.getPreferredSize().height));
                actions.add(used);
                return;
            }
            if (!profile.linkedMode()) return;
            String target = sessions.boundTarget(profile.id()).map(SessionProfile::id).orElse("");
            updating = true;
            for (SessionBinds.Choice choice : SessionBinds.choices(sessions, profile)) {
                bind.addItem(choice);
                if (choice.id().equals(target)) bind.setSelectedItem(choice);
            }
            updating = false;
            bind.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                                                              boolean focus) {
                    JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
                    if (index >= 0 && value instanceof SessionBinds.Choice choice && !choice.problem().isEmpty()) {
                        label.setText(choice.label() + "  — " + choice.problem());
                        if (!selected) label.setForeground(UiPalette.muted());
                    }
                    return label;
                }
            });
            bind.setToolTipText("⇄ Send this profile's requests with another linked profile's session (runtime only)");
            bind.addActionListener(event -> pickBind());
            JLabel arrow = new JLabel("⇄");
            arrow.setForeground(target.isEmpty() ? UiPalette.muted() : UiPalette.Tone.WARN.foreground());
            Dimension size = bind.getPreferredSize();
            bind.setPreferredSize(new Dimension(Math.min(size.width, BIND_WIDTH), size.height)); // long names must not widen the row
            bind.setMaximumSize(bind.getPreferredSize());
            bind.setMinimumSize(new Dimension(60, size.height));
            actions.add(arrow);
            actions.add(bind);
            if (!target.isEmpty()) {
                JButton reset = StyledButton.icon("↺", "Back to own session (None)");
                reset.addActionListener(event -> bind.setSelectedIndex(0));
                actions.add(reset);
            }
        }

        private void pickBind() {
            if (updating || !(bind.getSelectedItem() instanceof SessionBinds.Choice choice)) return;
            String result = SessionBinds.apply(sessions, profile, choice);
            if (result == null) return;
            if (result.startsWith("Cannot")) Toast.warn(SessionQuickPanel.this, result);
            else Toast.success(SessionQuickPanel.this, result);
            refresh(); // reverts a refused choice and shows the new bind
        }

        private void toggleEnabled() {
            enabled.setSelected(profile.enabled()); // the stored value until the save below
            SessionProfile current = sessions.profiles().stream().filter(p -> p.id().equals(profile.id())).findFirst()
                    .orElse(profile);
            EnabledToggle.toggle(enabled, "Session profile", EnabledToggle.row(current.name(), current.enabled(),
                    () -> List.of("Live requests in its scope go out without this session",
                            "Scheduled re-authentication for it stops"),
                    value -> sessions.saveProfile(current.withEnabled(value))), SessionQuickPanel.this::refresh);
        }

        private void retryNow() {
            retry.setEnabled(false);
            pill.setText("Login running…");
            pill.setTone(UiPalette.Tone.INFO);
            new SwingWorker<SessionAuthenticationResult, Void>() {
                @Override protected SessionAuthenticationResult doInBackground() {
                    return sessions.retryNow(profile.id());
                }

                @Override protected void done() {
                    try {
                        SessionAuthenticationResult result = get();
                        String text = profile.name() + ": " + SessionActionMenu.describe(SessionAction.AUTO, result);
                        if (result.outcome() == SessionAuthenticationResult.Outcome.FAILED) Toast.error(SessionQuickPanel.this, text);
                        else Toast.success(SessionQuickPanel.this, text);
                    } catch (Exception exception) {
                        if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
                        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                        CorestraLog.warn(CorestraLog.Area.SESSION, "Sessions", "Retry now failed", CorestraLog.describe(cause));
                        Toast.error(SessionQuickPanel.this, "Retry now failed: " + cause.getMessage());
                    }
                    refresh();
                }
            }.execute();
        }

        private void run(SessionAction action) {
            if (action == SessionAction.CLEAR && !MessageDialogs.confirm(SessionQuickPanel.this,
                    "Clear the stored values of \"" + profile.name() + "\"? Credentials are kept; the next request logs in again if it can.",
                    "Clear stored values", "Clear stored values", "Keep")) {
                return;
            }
            pill.setText(action.label() + " running…");
            pill.setTone(UiPalette.Tone.INFO);
            new SwingWorker<SessionAuthenticationResult, Void>() {
                @Override protected SessionAuthenticationResult doInBackground() {
                    return sessions.run(profile.id(), action);
                }

                @Override protected void done() {
                    try {
                        SessionAuthenticationResult result = get();
                        String text = profile.name() + ": " + SessionActionMenu.describe(action, result);
                        if (result.outcome() == SessionAuthenticationResult.Outcome.FAILED) Toast.error(SessionQuickPanel.this, text);
                        else Toast.show(SessionQuickPanel.this, text);
                    } catch (Exception exception) {
                        if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
                        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                        CorestraLog.warn(CorestraLog.Area.SESSION, "Sessions", action.label() + " failed",
                                CorestraLog.describe(cause));
                        Toast.error(SessionQuickPanel.this, action.label() + " failed: " + cause.getMessage());
                    }
                    refresh();
                }
            }.execute();
        }
    }
}
