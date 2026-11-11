package com.minecraftaibridge.schematics;

import java.util.Locale;

public final class SchematicException extends Exception {
    public enum Code {
        SCHEMATICS_DIRECTORY_UNAVAILABLE,
        INVALID_FILE_NAME,
        FILE_NOT_FOUND,
        FILE_NOT_REGULAR,
        PATH_OUTSIDE_DIRECTORY,
        UNSUPPORTED_FORMAT,
        FILE_TOO_LARGE,
        INVALID_SCHEMATIC,
        LIMITS_EXCEEDED,
        INVALID_SEARCH_TERM
    }

    private final Code code;

    public SchematicException(Code code) {
        super(code.name().toLowerCase(Locale.ROOT));
        this.code = code;
    }

    public SchematicException(Code code, Throwable cause) {
        super(code.name().toLowerCase(Locale.ROOT), cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
