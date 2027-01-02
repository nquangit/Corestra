package dev.nquangit.corestra.ui.websocket;

import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.actions.InsertVariableAction;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.integration.ProfileVariableSource;
import dev.nquangit.corestra.shadow.ShadowRequest;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.websocket.ActorSockets;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * "Open this WebSocket as actors": pick actors, Connect (one socket each, the upgrade request rendered with that actor's
 * auth), type a message ({@code {{auth.*}}} and the other placeholders become each actor's own value when sent), Send to all, and
 * read what each actor received side by side. Facts only, no verdict.
 */
public final class WebSocketActorsView extends JPanel {
    public static final String TITLE = "Open this WebSocket as actors…";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final ActorSockets sockets;
    private final ShadowRequest upgrade;
    private final Supplier<List<AuthProfile>> profiles;
    private final Map<String, JCheckBox> actors = new LinkedHashMap<>();
    private final JPanel columns = new JPanel(new GridLayout(1, 0, 6, 0));
    private final JTextArea message = new JTextArea(4, 40);
    private final JButton connect = StyledButton.primary("Connect");
    private final JButton send = StyledButton.neutral("Send to all");
    /** What the last Send to all did; before that, what the box accepts. */
    private final WrappedText status = new WrappedText("{{auth.token}}, {{credentials.user}}, {{totp:credentials.otp}}…"
            + " become each actor's own value when sent; an actor without that value is not sent the message.", 620);
    private boolean sending;
    private boolean connecting;
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private List<ActorSockets.Lane> shownLanes;
    private final List<Column> shown = new java.util.ArrayList<>();

    public WebSocketActorsView(ActorSockets sockets, ShadowRequest upgrade, Supplier<List<AuthProfile>> profiles) {
        super(new BorderLayout(0, 6));
        this.sockets = sockets;
        this.upgrade = upgrade;
        this.profiles = profiles;
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        JPanel picker = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        picker.add(new JLabel("Actors"));
        for (AuthProfile profile : AuthProfile.anonymousLast(profiles.get())) {
            if (!profile.enabled()) continue;
            JCheckBox box = new JCheckBox(profile.label(), !profile.anonymous());
            actors.put(profile.id(), box);
            picker.add(box);
        }
        if (actors.isEmpty()) picker.add(new JLabel("no enabled Auth Profile (Authentication > Auth Profiles)"));
        JButton closeAll = StyledButton.neutral("Close sockets");
        picker.add(connect);
        picker.add(closeAll);
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(new WrappedText(upgrade.url() + " · each actor's copy of the upgrade request: captured identity removed,"
                + " the actor's auth added (as Access Testing). Burp opens the sockets; nothing is stored.", 620), BorderLayout.NORTH);
        top.add(picker, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        message.setFont(new Font(Font.MONOSPACED, Font.PLAIN, message.getFont().getSize()));
        message.setLineWrap(true);
        JPanel composer = new JPanel(new BorderLayout(6, 0));
        composer.add(new JScrollPane(message), BorderLayout.CENTER);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(send, BorderLayout.NORTH);
        JButton insert = StyledButton.neutral("Insert variable…");
        insert.setToolTipText("Insert a placeholder at the caret" + Hotkeys.hint(HotkeyAction.INSERT_VARIABLE));
        insert.addActionListener(event -> insertVariable());
        buttons.add(insert, BorderLayout.SOUTH);
        message.getActionMap().put("insertVariable", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                insertVariable();
            }
        });
        HotkeyBinder.bind(message, JComponent.WHEN_FOCUSED, HotkeyAction.INSERT_VARIABLE, "insertVariable");
        composer.add(status, BorderLayout.SOUTH);
        composer.add(buttons, BorderLayout.EAST);
        message.setToolTipText(Tooltips.text("Sent as one text message to every open socket, filled with that actor's values"));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, columns, composer);
        split.setResizeWeight(0.8);
        add(split, BorderLayout.CENTER);

        connect.addActionListener(event -> connect());
        closeAll.addActionListener(event -> sockets.close());
        send.addActionListener(event -> send());
        send.setEnabled(false);
        sockets.addListener(this::queueRefresh);
        refresh();
    }

    /** A socket is open, something was logged or a message is typed: closing would lose it. */
    boolean inUse() {
        return !message.getText().isBlank() || sockets.lanes().stream().anyMatch(lane -> lane.total() > 0
                || lane.state() == ActorSockets.State.OPEN || lane.state() == ActorSockets.State.CONNECTING);
    }

    /**
     * Opens the view in a drawer that stays across tabs. In use, it is set aside with its sockets open instead of
     * closed; closing it (✕, asked first) closes the sockets, then runs {@code onClosed}.
     */
    public static Drawer.Handle open(Component anchor, ActorSockets sockets, ShadowRequest upgrade, Supplier<List<AuthProfile>> profiles,
                                     Runnable onClosed) {
        WebSocketActorsView view = new WebSocketActorsView(sockets, upgrade, profiles);
        // The time keeps two opens apart: the same path on another host or with another token is another conversation.
        Drawer.Handle handle = Drawer.open(anchor, new Drawer.Spec("WebSocket as actors · " + upgrade.authority() + upgrade.path()
                + " · opened " + TIME.format(java.time.Instant.now())).body(view)
                .draft("websocket.actors", view::inUse, "Close the sockets and drop their messages?", "Close the sockets", "Keep them open")
                .global(true).width(0.7, 560, 1400).onClosed(() -> {
                    sockets.close();
                    onClosed.run();
                })
                .footerText("A click outside or Esc keeps the sockets open (bring it back from the rail) · Close ends them"));
        if (view.getParent() == null) onClosed.run(); // the user went back to the conversation already open
        return handle;
    }

    private void connect() {
        List<String> chosen = actors.entrySet().stream().filter(e -> e.getValue().isSelected()).map(Map.Entry::getKey).toList();
        if (chosen.isEmpty()) {
            Toast.warn(this, "Tick at least one actor");
            return;
        }
        connecting = true;
        refresh();
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                sockets.connect(upgrade, chosen);
                return null;
            }

            @Override
            protected void done() {
                connecting = false;
                connect.setText("Reconnect");
                refresh();
            }
        }.execute();
    }

    private void send() {
        String text = message.getText();
        if (text.isEmpty() || sending) return;
        sending = true;
        refresh();
        status.setText("Sending…" + (text.contains("totp") ? " A TOTP code already used waits for the next one (usually 30 s);"
                + " actors sharing a secret wait one after another, one period each." : ""));
        new SwingWorker<ActorSockets.Sent, Void>() {
            @Override
            protected ActorSockets.Sent doInBackground() {
                return sockets.send(text);
            }

            @Override
            protected void done() {
                sending = false;
                refresh();
                try {
                    status.setText(TIME.format(java.time.Instant.now()) + " · " + summary(get()));
                } catch (Exception failure) {
                    status.setText("Not sent: " + failure.getMessage());
                }
            }
        }.execute();
    }

    static String summary(ActorSockets.Sent sent) {
        return "Sent to " + sent.to().size() + " actor(s)" + (sent.notTo().isEmpty() ? ""
                : " · not sent to " + sent.notTo().size() + ": " + String.join(", ", sent.notTo()) + " (their columns say why)");
    }

    private void insertVariable() {
        List<Map.Entry<String, Map<String, String>>> values = profiles.get().stream()
                .filter(p -> actors.containsKey(p.id()) && actors.get(p.id()).isSelected())
                .map(p -> Map.entry(p.name(), ProfileVariableSource.values(p))).toList();
        InsertVariableAction.choose(message, "Each ticked actor's own value goes in when sent", values);
    }

    private void queueRefresh() {
        if (refreshQueued.compareAndSet(false, true)) SwingUtilities.invokeLater(() -> {
            refreshQueued.set(false);
            refresh();
        });
    }

    private void refresh() {
        List<ActorSockets.Lane> lanes = sockets.lanes();
        // A Reconnect during a send would replace the columns that say what happened to the message.
        connect.setEnabled(!sending && !connecting);
        send.setEnabled(!sending && lanes.stream().anyMatch(lane -> lane.state() == ActorSockets.State.OPEN));
        if (lanes != shownLanes) { // a new Connect; otherwise the logs keep their scroll position and selection
            shownLanes = lanes;
            shown.clear();
            columns.removeAll();
            if (lanes.isEmpty()) {
                columns.add(new WrappedText("Tick actors and press Connect: one socket per actor opens here.", 420));
            }
            for (ActorSockets.Lane lane : lanes) {
                Column column = new Column(lane);
                shown.add(column);
                columns.add(column);
            }
            columns.revalidate();
            columns.repaint();
        }
        shown.forEach(Column::update);
    }

    /** One actor's state and log; new messages are appended. */
    private static final class Column extends JPanel {
        private final ActorSockets.Lane lane;
        private final JLabel heading = new JLabel();
        private final JTextArea log = new JTextArea();
        private long logged;
        private int lines;

        Column(ActorSockets.Lane lane) {
            super(new BorderLayout(0, 2));
            this.lane = lane;
            heading.setFont(heading.getFont().deriveFont(Font.BOLD));
            add(heading, BorderLayout.NORTH);
            log.setName("webSocketLog");
            log.setEditable(false);
            log.setLineWrap(true);
            log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, log.getFont().getSize()));
            add(new JScrollPane(log), BorderLayout.CENTER);
        }

        void update() {
            heading.setText(lane.name() + " · " + label(lane.state()));
            heading.setToolTipText(Tooltips.text(lane.detail()));
            ActorSockets.Log now = lane.log();
            long total = now.total();
            if (total == logged) return;
            List<ActorSockets.Message> kept = now.messages();
            int fresh = (int) Math.min(total - logged, kept.size());
            boolean rebuild = lines + fresh > kept.size() + 500; // the lane dropped old messages: drop them here too
            StringBuilder text = new StringBuilder();
            for (ActorSockets.Message m : rebuild ? kept : kept.subList(kept.size() - fresh, kept.size())) {
                text.append(TIME.format(m.at())).append(switch (m.direction()) {
                    case SENT -> " → ";
                    case RECEIVED -> " ← ";
                    case NOTE -> " — ";
                }).append(m.text()).append('\n');
            }
            if (rebuild) log.setText(text.toString()); else log.append(text.toString());
            lines = rebuild ? kept.size() : lines + fresh;
            logged = total;
        }
    }

    private static String label(ActorSockets.State state) {
        return switch (state) {
            case CONNECTING -> "connecting…";
            case OPEN -> "open";
            case FAILED -> "failed";
            case CLOSED -> "closed";
        };
    }
}
