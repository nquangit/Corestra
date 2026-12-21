package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.DeserializationProblemHandler;
import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.nquangit.corestra.diagnostics.CorestraLog;

import java.io.IOException;

/**
 * Jackson mapper for stored and imported Corestra documents. A field written by a newer Corestra is skipped with a WARN
 * instead of failing the whole document (which would quarantine it and let defaults overwrite it). Unknown enum values
 * still fail: reading them as some default could silently change what a rule does.
 */
public final class StoredJson {
    private StoredJson() { }

    /** A mapper whose skipped fields are logged under {@code what} (e.g. "Flowise flows"). */
    public static ObjectMapper mapper(String what) {
        return JsonMapper.builder()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .addHandler(new NewerFields(what))
                .build();
    }

    private static final class NewerFields extends DeserializationProblemHandler {
        private final String what;

        NewerFields(String what) {
            this.what = what;
        }

        @Override
        public boolean handleUnknownProperty(DeserializationContext context, JsonParser parser,
                JsonDeserializer<?> deserializer, Object beanOrClass, String propertyName) throws IOException {
            Class<?> type = beanOrClass instanceof Class<?> c ? c : beanOrClass.getClass();
            CorestraLog.warn(CorestraLog.Area.STORAGE, what, "Ignored unknown field '" + propertyName + "' in "
                    + type.getSimpleName() + " (saved by a newer Corestra?)", "");
            parser.skipChildren();
            return true;
        }
    }
}
