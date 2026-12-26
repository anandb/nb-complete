package github.anandb.netbeans.manager;

import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.HarnessCatalog;

/**
 * Live state of one ACP connection: the harness resolved for it and the
 * capabilities the agent advertised in the {@code initialize} response.
 * {@link ServerProcessLifecycle} owns one instance for its whole life and calls
 * {@link #reset()} at every spawn, so the advertised flags (and harness) of a
 * previous connection never leak into the next one.
 * Fully encapsulated: every field is private behind a getter and a setter.
 */
final class ConnectedSession {

    /** Harness resolved for this connection, with runtime-stamped capability flags. */
    private volatile Harness harness = HarnessCatalog.UNKNOWN;

    /**
     * Whether this agent advertised {@code sessionCapabilities.close} in the
     * {@code initialize} response. Per connection, not part of the static
     * catalog: ACP forbids calling {@code session/close} on an agent that did
     * not advertise it, so every close is gated on this.
     */
    private volatile boolean sessionCloseSupported;

    /**
     * Whether this agent advertised {@code sessionCapabilities.delete}. Like {@code close},
     * it is per connection, so a delete is gated on the handshake rather than the catalog.
     */
    private volatile boolean sessionDeleteSupported;

    /** Whether this agent advertised {@code sessionCapabilities.fork}, per connection. */
    private volatile boolean sessionForkSupported;

    /** Whether this agent advertised {@code sessionCapabilities.resume}, per connection. */
    private volatile boolean sessionResumeSupported;

    /**
     * Set when a {@code session/load} request fails with JSON-RPC
     * {@code -32601}. Some agents advertise {@code loadSession} but do not
     * implement the method; the flag is per server process and stops the client
     * from clearing and re-issuing a load it knows cannot succeed.
     */
    private volatile boolean sessionLoadUnsupported;

    /** Whether the agent advertised {@code promptCapabilities.embeddedContext}. */
    private volatile boolean embeddedContextSupported;

    /** Whether the agent advertised {@code promptCapabilities.image}. */
    private volatile boolean imageSupported;

    /** Whether the agent advertised {@code promptCapabilities.audio}. */
    private volatile boolean audioSupported;

    /** Whether the agent advertised {@code mcpCapabilities.http}. */
    private volatile boolean mcpHttpSupported;

    /** Whether the agent advertised {@code mcpCapabilities.sse}. */
    private volatile boolean mcpSseSupported;

    /** Whether the agent advertised standard client-provided {@code systemPrompt} support. */
    private volatile boolean systemPromptSupported;

    /** Whether the agent advertised Antigravity's {@code _meta.antigravity.systemPrompt.append}. */
    private volatile boolean antigravitySystemPromptSupported;

    /** Whether the agent advertised a bare {@code _meta.systemPrompt} ({@code append}/{@code replace}) —
     *  the shape {@code @automatalabs/pi-acp} (and claude-agent-acp) reads on session requests. */
    private volatile boolean metaSystemPromptSupported;

    /**
     * Whether this agent advertised the {@code _session/steering} extension at
     * {@code _meta.steering.supported} in the {@code initialize} response. Per connection,
     * like {@code sessionCapabilities.close}: it decides whether a mid-turn message is
     * injected into the running turn instead of being queued.
     */
    private volatile boolean sessionSteeringSupported;

    /**
     * Whether Dirac advertised {@code dev.dirac/whisper} at
     * {@code agentCapabilities._meta} in the {@code initialize} response. Per connection:
     * older builds ignore the notification, so mid-turn input queues until it is advertised.
     */
    private volatile boolean whisperSteeringSupported;
    private volatile boolean kiroSteerSupported;

    /** Clears every advertised flag and the held harness for a fresh connection. */
    void reset() {
        harness = HarnessCatalog.UNKNOWN;
        sessionCloseSupported = false;
        sessionDeleteSupported = false;
        sessionForkSupported = false;
        sessionResumeSupported = false;
        sessionLoadUnsupported = false;
        embeddedContextSupported = false;
        imageSupported = false;
        audioSupported = false;
        mcpHttpSupported = false;
        mcpSseSupported = false;
        systemPromptSupported = false;
        antigravitySystemPromptSupported = false;
        metaSystemPromptSupported = false;
        sessionSteeringSupported = false;
        whisperSteeringSupported = false;
        kiroSteerSupported = false;
    }

    Harness harness() {
        return harness;
    }

    void setHarness(Harness harness) {
        this.harness = harness;
    }

    boolean isSessionCloseSupported() {
        return sessionCloseSupported;
    }

    void setSessionCloseSupported(boolean sessionCloseSupported) {
        this.sessionCloseSupported = sessionCloseSupported;
    }

    boolean isSessionDeleteSupported() {
        return sessionDeleteSupported;
    }

    void setSessionDeleteSupported(boolean sessionDeleteSupported) {
        this.sessionDeleteSupported = sessionDeleteSupported;
    }

    boolean isSessionForkSupported() {
        return sessionForkSupported;
    }

    void setSessionForkSupported(boolean sessionForkSupported) {
        this.sessionForkSupported = sessionForkSupported;
    }

    boolean isSessionResumeSupported() {
        return sessionResumeSupported;
    }

    void setSessionResumeSupported(boolean sessionResumeSupported) {
        this.sessionResumeSupported = sessionResumeSupported;
    }

    boolean isSessionLoadUnsupported() {
        return sessionLoadUnsupported;
    }

    void setSessionLoadUnsupported(boolean sessionLoadUnsupported) {
        this.sessionLoadUnsupported = sessionLoadUnsupported;
    }

    boolean isEmbeddedContextSupported() {
        return embeddedContextSupported;
    }

    void setEmbeddedContextSupported(boolean embeddedContextSupported) {
        this.embeddedContextSupported = embeddedContextSupported;
    }

    boolean isImageSupported() {
        return imageSupported;
    }

    void setImageSupported(boolean imageSupported) {
        this.imageSupported = imageSupported;
    }

    boolean isAudioSupported() {
        return audioSupported;
    }

    void setAudioSupported(boolean audioSupported) {
        this.audioSupported = audioSupported;
    }

    boolean isMcpHttpSupported() {
        return mcpHttpSupported;
    }

    void setMcpHttpSupported(boolean mcpHttpSupported) {
        this.mcpHttpSupported = mcpHttpSupported;
    }

    boolean isMcpSseSupported() {
        return mcpSseSupported;
    }

    void setMcpSseSupported(boolean mcpSseSupported) {
        this.mcpSseSupported = mcpSseSupported;
    }

    boolean isSystemPromptSupported() {
        return systemPromptSupported;
    }

    void setSystemPromptSupported(boolean systemPromptSupported) {
        this.systemPromptSupported = systemPromptSupported;
    }

    boolean isAntigravitySystemPromptSupported() {
        return antigravitySystemPromptSupported;
    }

    void setAntigravitySystemPromptSupported(boolean antigravitySystemPromptSupported) {
        this.antigravitySystemPromptSupported = antigravitySystemPromptSupported;
    }

    boolean isMetaSystemPromptSupported() {
        return metaSystemPromptSupported;
    }

    void setMetaSystemPromptSupported(boolean metaSystemPromptSupported) {
        this.metaSystemPromptSupported = metaSystemPromptSupported;
    }

    /** Whether the agent advertised any client-provided {@code systemPrompt} transport. */
    boolean isAnySystemPromptSupported() {
        return systemPromptSupported || antigravitySystemPromptSupported || metaSystemPromptSupported;
    }

    boolean isSessionSteeringSupported() {
        return sessionSteeringSupported;
    }

    void setSessionSteeringSupported(boolean sessionSteeringSupported) {
        this.sessionSteeringSupported = sessionSteeringSupported;
    }

    boolean isWhisperSteeringSupported() {
        return whisperSteeringSupported;
    }

    void setWhisperSteeringSupported(boolean whisperSteeringSupported) {
        this.whisperSteeringSupported = whisperSteeringSupported;
    }

    boolean isKiroSteerSupported() {
        return kiroSteerSupported;
    }

    void setKiroSteerSupported(boolean kiroSteerSupported) {
        this.kiroSteerSupported = kiroSteerSupported;
    }
}
