package io.temporal.demos.novabank.worker.model;

import com.fasterxml.jackson.databind.annotation.EnumNaming;
import com.fasterxml.jackson.databind.EnumNamingStrategies;

@EnumNaming(EnumNamingStrategies.UpperCamelCaseStrategy.class)
public enum IdType {
    PASSPORT,
    NATIONAL_ID,
    DRIVING_LICENSE;

    /**
     * Human-facing name of this document type, for UI text.
     * Serialization keeps using the {@link EnumNaming} strategy.
     */
    public String displayName() {
        return switch (this) {
            case PASSPORT -> "Passport";
            case NATIONAL_ID -> "National ID";
            case DRIVING_LICENSE -> "Driving license";
        };
    }
}
