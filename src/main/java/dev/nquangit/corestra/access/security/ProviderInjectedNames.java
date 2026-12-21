package dev.nquangit.corestra.access.security;

import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The header, query and cookie names the project's Auth Providers put an actor's identity in (the names
 * {@code AuthInjectionRuleRenderer.identityScrubber} removes), for redaction. Recomputed only when the
 * providers change.
 */
public final class ProviderInjectedNames implements Supplier<Set<String>> {
    private final Supplier<List<AuthProvider>> providers;
    private List<AuthProvider> lastProviders;
    private Set<String> lastNames = Set.of();

    /**
     * Creates the supplier.
     *
     * @param providers the project's current Auth Providers
     */
    public ProviderInjectedNames(Supplier<List<AuthProvider>> providers) {
        this.providers = Objects.requireNonNull(providers, "providers");
    }

    @Override
    public synchronized Set<String> get() {
        List<AuthProvider> current = Objects.requireNonNullElse(providers.get(), List.of());
        if (!current.equals(lastProviders)) {
            lastProviders = List.copyOf(current);
            lastNames = names(current);
        }
        return lastNames;
    }

    /**
     * Returns every name the providers inject.
     *
     * @param providers auth providers
     * @return lower-case names
     */
    static Set<String> names(Collection<AuthProvider> providers) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (AuthProvider provider : providers) {
            // config() lines: header=a,b / query=c / cookie=d (only the provider's own names, no defaults).
            for (String line : AuthInjectionRuleRenderer.identityScrubber(null, provider).config().split("\\R")) {
                int equals = line.indexOf('=');
                for (String name : line.substring(equals + 1).split(",")) {
                    if (!name.isBlank()) {
                        names.add(name.strip().toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
        }
        return Set.copyOf(names);
    }
}
