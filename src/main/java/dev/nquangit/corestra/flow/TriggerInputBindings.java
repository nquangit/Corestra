package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Profile references used only when an automatic trigger executes its flow. */
public record TriggerInputBindings(String authProfileId, String dataProfileId, List<String> excludedTargetRuleIds) {
    /** Stored in place of an Auth Profile id: the user the triggering request's session belongs to, found on every run. */
    public static final String SAME_USER = "@session";

    /** Creates optional references; absent fields in older documents mean None. */
    @JsonCreator
    public TriggerInputBindings(@JsonProperty("authProfileId") String authProfileId,
                                @JsonProperty("dataProfileId") String dataProfileId,
                                @JsonProperty("excludedTargetRuleIds") List<String> excludedTargetRuleIds) {
        this.authProfileId = authProfileId == null ? "" : authProfileId.strip();
        this.dataProfileId = dataProfileId == null ? "" : dataProfileId.strip();
        this.excludedTargetRuleIds = excludedTargetRuleIds == null ? List.of() : excludedTargetRuleIds.stream()
                .map(id -> {
                    if (id == null || id.isBlank()) throw new IllegalArgumentException("Excluded target rule ID must not be blank");
                    return id.strip();
                }).distinct().toList();
    }

    /** Creates profile selections with all target injection rules retained. */
    public TriggerInputBindings(String authProfileId, String dataProfileId) {
        this(authProfileId, dataProfileId, List.of());
    }

    /** Returns bindings without external profiles. */
    public static TriggerInputBindings none() { return new TriggerInputBindings("", ""); }

    /** Whether the Auth Profile follows the triggering request's session. */
    public boolean sameUserAsSession() { return SAME_USER.equals(authProfileId); }

    /** Copy with another Auth Profile (blank = none). */
    public TriggerInputBindings withAuthProfile(String id) {
        return new TriggerInputBindings(id, dataProfileId, excludedTargetRuleIds);
    }

    /** Whether a profile was explicitly selected. */
    public boolean hasProfiles() { return !authProfileId.isEmpty() || !dataProfileId.isEmpty(); }
}
