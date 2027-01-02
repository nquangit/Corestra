package dev.nquangit.corestra.manual;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.session.SessionProfile;

import java.util.*;

/** One actor of a manual flow: profile ids and session choice only, never secret values. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ManualLane(@JsonProperty("id") String id, @JsonProperty("name") String name,
                         @JsonProperty("authProfileId") String authProfileId, @JsonProperty("dataProfileId") String dataProfileId,
                         @JsonProperty("sessionMode") ManualRunOptions.Mode sessionMode, @JsonProperty("sessionProfileId") String sessionProfileId,
                         @JsonProperty("stripIdentity") boolean stripIdentity) {
    public static final int MAX_LANES = 8;

    public ManualLane {
        id = clean(id);
        name = clean(name);
        if (name.isEmpty()) name = "Actor";
        authProfileId = clean(authProfileId);
        dataProfileId = clean(dataProfileId);
        if (sessionMode == null) sessionMode = ManualRunOptions.Mode.SCOPED;
        sessionProfileId = clean(sessionProfileId);
        if (sessionMode == ManualRunOptions.Mode.FIXED && sessionProfileId.isEmpty()) throw new IllegalArgumentException("Choose a Session Profile for " + name);
    }

    /** Keeps captured identity (cookies, Authorization) in the request; only session injection changes it. */
    public ManualLane(String id, String name, String authProfileId, String dataProfileId, ManualRunOptions.Mode sessionMode, String sessionProfileId) {
        this(id, name, authProfileId, dataProfileId, sessionMode, sessionProfileId, false);
    }

    /** Same lane, stripping (or keeping) the captured identity before its session is applied. */
    public ManualLane withStripIdentity(boolean value) {
        return new ManualLane(id, name, authProfileId, dataProfileId, sessionMode, sessionProfileId, value);
    }

    /** Same lane under another name. */
    public ManualLane withName(String value) {
        return new ManualLane(id, value, authProfileId, dataProfileId, sessionMode, sessionProfileId, stripIdentity);
    }

    private static String clean(String value) { return value == null ? "" : value.strip(); }

    /** New lane for an Auth Profile: FIXED on its enabled linked Session profile, else SCOPED. Random UUID id. */
    public static ManualLane forAuthProfile(String name, String authProfileId, String dataProfileId, List<SessionProfile> sessionProfiles) {
        String auth = clean(authProfileId);
        Optional<SessionProfile> linked = auth.isEmpty() ? Optional.empty() : sessionProfiles.stream()
                .filter(p -> p.enabled() && auth.equals(p.linkedAuthProfileId())).findFirst();
        return new ManualLane(UUID.randomUUID().toString(), name, auth, dataProfileId,
                linked.isPresent() ? ManualRunOptions.Mode.FIXED : ManualRunOptions.Mode.SCOPED, linked.map(SessionProfile::id).orElse(""));
    }

    /** Rejects lane sets that exceed MAX_LANES, repeat an id, or would resolve two lanes to the same session. */
    public static void validate(List<ManualLane> lanes) {
        validate(lanes, Map.of());
    }

    /**
     * Like {@link #validate(List)}, also comparing sessions after runtime Session Handler binds
     * (source → target): two lanes that end up on one session conflict.
     */
    public static void validate(List<ManualLane> lanes, Map<String, String> binds) {
        if (lanes.size() > MAX_LANES) throw new IllegalArgumentException("At most " + MAX_LANES + " actors per flow");
        Map<String, ManualLane> ids = new HashMap<>();
        Map<String, ManualLane> fixed = new HashMap<>();
        ManualLane shared = null;
        for (ManualLane lane : lanes) {
            ManualLane other = ids.putIfAbsent(lane.id(), lane);
            if (other != null) throw conflict(other, lane, "have the same id");
            if (lanes.size() < 2) continue;
            switch (lane.sessionMode()) {
                case FIXED -> {
                    String session = binds.getOrDefault(lane.sessionProfileId(), lane.sessionProfileId());
                    other = fixed.putIfAbsent(session, lane);
                    if (other != null) throw conflict(other, lane, other.sessionProfileId().equals(lane.sessionProfileId())
                            ? "use the same Session Profile" : "use the same session (a Session Profile is bound to another)");
                }
                case SCOPED, ASK -> {
                    if (shared != null) throw conflict(shared, lane, "would both use the scoped session; pick a Session Profile for each");
                    shared = lane;
                }
                case NONE -> { }
            }
        }
        if (shared != null) {
            for (ManualLane lane : lanes) {
                if (lane.sessionMode() == ManualRunOptions.Mode.FIXED
                        && binds.containsValue(binds.getOrDefault(lane.sessionProfileId(), lane.sessionProfileId()))) {
                    throw conflict(shared, lane, "may use the same session (a scoped Session Profile is bound to it); unbind or pick another Session Profile");
                }
            }
        }
    }

    private static IllegalArgumentException conflict(ManualLane a, ManualLane b, String what) {
        return new IllegalArgumentException("Actors \"" + a.name() + "\" and \"" + b.name() + "\" " + what);
    }

    /** The run options for this lane, keeping tool and extra origins from base. */
    public ManualRunOptions options(ManualRunOptions base) {
        return new ManualRunOptions(sessionMode, sessionProfileId, base.tool(), base.additionalOrigins(), stripIdentity);
    }
}
