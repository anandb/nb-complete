package github.anandb.netbeans.manager;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;
import org.openide.awt.NotificationDisplayer;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.support.Logger;

class AcpReconnectManager {

    private static final Logger LOG = Logger.from(AcpReconnectManager.class);

    private int restartCount = 0;
    private long lastRestartTime = 0;
    private static final int MAX_RESTARTS = 3;
    private static final long RESTART_RESET_INTERVAL = 300000;

    private final BooleanSupplier isClosing;
    private final Supplier<Process> serverProcess;
    private final AtomicReference<AcpProtocolClient> rpcClient;
    private final Runnable crashHandler;
    private final Supplier<Consumer<String>> statusListener;
    private final Supplier<RequestProcessor> reconnectRP;
    private final Consumer<RequestProcessor.Task> setReconnectTask;
    private volatile String lastDisconnectReason;

    /** Guards re-entry: closing the stale client notifies disconnection again. */
    private boolean handling;

    AcpReconnectManager(
            BooleanSupplier isClosing,
            Supplier<Process> serverProcess,
            AtomicReference<AcpProtocolClient> rpcClient,
            Runnable crashHandler,
            Supplier<Consumer<String>> statusListener,
            Supplier<RequestProcessor> reconnectRP,
            Consumer<RequestProcessor.Task> setReconnectTask) {
        this.isClosing = isClosing;
        this.serverProcess = serverProcess;
        this.rpcClient = rpcClient;
        this.crashHandler = crashHandler;
        this.statusListener = statusListener;
        this.reconnectRP = reconnectRP;
        this.setReconnectTask = setReconnectTask;
    }

    /**
     * One broken pipe must stay one drop: {@link AcpProtocolClient#close()} reports a
     * disconnection itself, so retiring the stale client below calls straight back in —
     * which used to draw a second balloon and spend a second restart slot.
     */
    synchronized void handleDisconnection(Runnable onStartServer) {
        if (handling) {
            LOG.fine("Ignoring re-entrant disconnection report");
            return;
        }
        handling = true;
        try {
            handleDisconnectionLocked(onStartServer);
        } finally {
            handling = false;
        }
    }

    private void handleDisconnectionLocked(Runnable onStartServer) {
        if (isClosing.getAsBoolean()) {
            // Double-get is safe here: serverProcess Supplier wraps an AtomicReference
            // that is written only once (ServerProcessLifecycle.start()) and cleared
            // only after destroy. In the synchronized context of this method the
            // value cannot change between the null check and pid().
            Process p = serverProcess.get();
            LOG.warn("handleDisconnection called while closing — returning early (PID: {0})",
                    pidLabel(p));
            return;
        }

        Process proc = serverProcess.get();
        LOG.warn("ACP server disconnected unexpectedly (PID: {0})",
                pidLabel(proc));

        if (proc != null && proc.isAlive()) {
            LOG.warn("Stale process PID {0} is still alive but pipes are broken — killing it",
                    proc.pid());
            // destroyForcibly() is a no-op on already-dead handles, so no isAlive guard needed.
            proc.descendants().forEach(ProcessHandle::destroyForcibly);
            proc.destroyForcibly();
            try {
                proc.waitFor(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        AcpProtocolClient staleClient = rpcClient.getAndSet(null);
        if (staleClient != null) {
            staleClient.close();
        } else {
            LOG.warn("rpcClient was already null in handleDisconnection — pending futures will never complete");
        }

        if (crashHandler != null) {
            try {
                crashHandler.run();
            } catch (Exception ex) {
                LOG.warn("Crash handler failed", ex);
            }
        }

        SwingUtilities.invokeLater(() -> {
            String reason = lastDisconnectReason;
            lastDisconnectReason = null;
            String detail = (reason != null && !reason.isEmpty()) ? reason : "Unknown error";
            // Two separate instances: one goes into the balloon/popup, the other
            // into the notifications tab — a JComponent can only have one parent.
            NotificationDisplayer.getDefault().notify(
                "ACP Server Disconnected",
                NotificationDisplayer.Priority.HIGH.getIcon(),
                createRestartNowDetails(detail, onStartServer),
                createRestartNowDetails(detail, onStartServer),
                NotificationDisplayer.Priority.HIGH
            );
        });

        long now = System.currentTimeMillis();
        if (now - lastRestartTime > RESTART_RESET_INTERVAL) {
            restartCount = 0;
        }

        if (restartCount < MAX_RESTARTS) {
            restartCount++;
            lastRestartTime = now;
            long delay = restartCount * 3000L;
            LOG.fine("Respawning ACP server in {0}ms (attempt {1}/{2})...",
                    new Object[]{delay, restartCount, MAX_RESTARTS});

            RequestProcessor rp = reconnectRP.get();
            if (rp != null) {
                RequestProcessor.Task task = rp.post(onStartServer, (int) delay);
                setReconnectTask.accept(task);
            }
        } else {
            LOG.severe("ACP server crashed {0} times within {1}ms. Giving up.",
                       new Object[]{MAX_RESTARTS, RESTART_RESET_INTERVAL});
            Consumer<String> listener = statusListener.get();
            if (listener != null) {
                listener.accept(NbBundle.getMessage(ProcessManager.class, "ERR_ServerCrashed", MAX_RESTARTS));
            }
        }
    }

    /** Builds the clickable "Restart now" details shown in the disconnect
     *  notification. Mirrors the LafPanel theme-switch pattern: a hand-cursor
     *  label that triggers an immediate server restart on click. The reason
     *  text is included so the balloon still conveys why it appeared. */
    private static JComponent createRestartNowDetails(String detail, Runnable onStartServer) {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setOpaque(false);
        JLabel msg = new JLabel(detail + " — "
                + NbBundle.getMessage(ProcessManager.class, "MSG_AttemptingReconnect"));
        panel.add(msg, BorderLayout.NORTH);
        JLabel link = new JLabel("<html><a href=\"#\">"
                + NbBundle.getMessage(ProcessManager.class, "LNK_RestartServerNow") + "</a></html>");
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (onStartServer != null) {
                    onStartServer.run();
                }
            }
        });
        panel.add(link, BorderLayout.SOUTH);
        return panel;
    }

    synchronized void resetThrottle() {
        restartCount = 0;
        lastRestartTime = 0;
    }

    void setLastDisconnectReason(String reason) {
        this.lastDisconnectReason = reason;
    }

    private static String pidLabel(Process p) {
        return p != null ? String.valueOf(p.pid()) : "unknown";
    }
}
