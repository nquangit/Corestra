package dev.nquangit.corestra.access.variable;

import java.security.SecureRandom;
import java.time.Clock;
import dev.nquangit.corestra.http.transform.DynamicValues;
import java.util.Objects;
import java.util.Optional;

/**
 * Default runtime value generator for built-in runtime variables.
 */
public final class DefaultRuntimeValueProvider implements RuntimeValueProvider {
    private final DynamicValues dynamicValues;

    /**
     * Creates a provider backed by {@link Clock#systemUTC()} and {@link SecureRandom}.
     */
    public DefaultRuntimeValueProvider() {
        this(Clock.systemUTC(), new SecureRandom());
    }

    /**
     * Creates a provider with injectable dependencies for deterministic tests.
     *
     * @param clock the clock used for runtime timestamps
     * @param secureRandom the random source used for generated values
     */
    public DefaultRuntimeValueProvider(Clock clock, SecureRandom secureRandom) {
        this.dynamicValues = new DynamicValues(Objects.requireNonNull(clock, "clock"),
                Objects.requireNonNull(secureRandom, "secureRandom"));
    }

    /**
     * Resolves a built-in runtime key.
     *
     * @param key the key inside the runtime scope
     * @return the generated value, or empty when unsupported
     */
    @Override
    public Optional<String> resolve(String key) {
        return dynamicValues.generate(Objects.requireNonNull(key, "key"));
    }
}
