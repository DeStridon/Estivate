package com.estivate.reconciliation;

import java.util.Objects;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DatabaseColumn {

    /** Field/column name (uses entity field name, not database column name) */
    public String name;

    /** SQL type (VARCHAR, INT, BIGINT, etc.) */
    public String type;

    /** Whether the field is nullable */
    public boolean nullable;

    /** Whether this field is auto-increment */
    public boolean autoIncrement;

    /** Default value if any */
    public String defaultValue;

    /** Character column length (e.g. VARCHAR(255) -> 255, DECIMAL(10,2) -> 10) */
    public Integer dimension;

    /** Numeric scale (e.g. DECIMAL(10,2) -> 2) */
    public Integer scale;

    public boolean equalsIgnoringNullable(DatabaseColumn other) {
        if (other == null) return false;
        if (!name.equalsIgnoreCase(other.name)) return false;
        if (!typeMatches(other.type)) return false;
        return true;
    }

    public boolean typeMatches(String otherType) {
        if (type == null && otherType == null) return true;
        if (type == null || otherType == null) return false;
        
        // Normalize type comparison (INT vs INTEGER, etc.)
        String normalizedThis = canonicalType(type);
        String normalizedOther = canonicalType(otherType);
        
        return normalizedThis.equalsIgnoreCase(normalizedOther);
    }

    /**
     * Annotation defaults are SQL literals ({@code 'ELIGIBLE'}, {@code b'1'}).
     * MySQL reports the stored value ({@code ELIGIBLE}, {@code true}, {@code 0}).
     */
    public static boolean sameDefault(String projected, String database, String projectedType, String databaseType) {
        return Objects.equals(
                canonicalDefault(projected, projectedType, databaseType),
                canonicalDefault(database, projectedType, databaseType));
    }

    /**
     * Turns an annotation default into a SQL DEFAULT expression for CREATE / ALTER.
     * Bare values such as {@code ELIGIBLE} become {@code 'ELIGIBLE'}.
     */
    public static String sqlDefaultLiteral(String defaultValue, String columnType) {
        if (defaultValue == null || defaultValue.isBlank()) {
            return null;
        }

        String value = defaultValue.trim();
        if (isAlreadySqlLiteral(value) || isSqlKeywordOrFunction(value)) {
            return value;
        }
        if (isBooleanType(columnType)) {
            Boolean bool = booleanLiteral(value);
            if (bool != null) {
                return bool.toString();
            }
        }
        if (isNumericType(columnType) && value.matches("-?\\d+(\\.\\d+)?")) {
            return value;
        }
        if (isStringOrEnumType(columnType) || needsQuotingAsString(value)) {
            return "'" + value.replace("'", "''") + "'";
        }
        return value;
    }

    private static String canonicalDefault(String value, String projectedType, String databaseType) {
        if (value == null) {
            return "NULL";
        }

        String literal = unquoteSqlLiteral(value.trim());
        if ("NULL".equalsIgnoreCase(literal)) {
            return "NULL";
        }
        if (isBooleanType(projectedType) || isBooleanType(databaseType)) {
            Boolean bool = booleanLiteral(literal);
            if (bool != null) {
                return bool.toString();
            }
        }
        return literal;
    }

    private static boolean isAlreadySqlLiteral(String value) {
        if (value.length() >= 3
                && (value.charAt(0) == 'b' || value.charAt(0) == 'B')
                && value.charAt(1) == '\''
                && value.charAt(value.length() - 1) == '\'') {
            return true;
        }
        return value.length() >= 2 && value.charAt(0) == '\'' && value.charAt(value.length() - 1) == '\'';
    }

    private static boolean isSqlKeywordOrFunction(String value) {
        String upper = value.toUpperCase();
        return "NULL".equals(upper)
                || "TRUE".equals(upper)
                || "FALSE".equals(upper)
                || "CURRENT_TIMESTAMP".equals(upper)
                || "CURRENT_DATE".equals(upper)
                || "CURRENT_TIME".equals(upper)
                || upper.startsWith("CURRENT_TIMESTAMP(")
                || upper.startsWith("NOW(")
                || upper.startsWith("UUID(");
    }

    private static boolean needsQuotingAsString(String value) {
        if (booleanLiteral(value) != null || value.matches("-?\\d+(\\.\\d+)?")) {
            return false;
        }
        return true;
    }

    private static String unquoteSqlLiteral(String value) {
        if (value.length() >= 3
                && (value.charAt(0) == 'b' || value.charAt(0) == 'B')
                && value.charAt(1) == '\''
                && value.charAt(value.length() - 1) == '\'') {
            return value.substring(2, value.length() - 1);
        }
        if (value.length() >= 2 && value.charAt(0) == '\'' && value.charAt(value.length() - 1) == '\'') {
            return value.substring(1, value.length() - 1).replace("''", "'");
        }
        return value;
    }

    private static Boolean booleanLiteral(String value) {
        if (value.equals("1") || value.equalsIgnoreCase("true")) {
            return Boolean.TRUE;
        }
        if (value.equals("0") || value.equalsIgnoreCase("false")) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static boolean isBooleanType(String sqlType) {
        return "BOOLEAN".equals(canonicalType(sqlType));
    }

    private static boolean isNumericType(String sqlType) {
        String type = canonicalType(sqlType);
        return "INT".equals(type)
                || "BIGINT".equals(type)
                || "SMALLINT".equals(type)
                || "TINYINT".equals(type)
                || "FLOAT".equals(type)
                || "DOUBLE".equals(type)
                || "DECIMAL".equals(type)
                || "NUMERIC".equals(type);
    }

    private static boolean isStringOrEnumType(String sqlType) {
        if (sqlType == null) {
            return false;
        }
        String upper = sqlType.toUpperCase().trim();
        if (upper.startsWith("ENUM")) {
            return true;
        }
        String type = canonicalType(sqlType);
        return "VARCHAR".equals(type)
                || "CHAR".equals(type)
                || "TEXT".equals(type)
                || "TINYTEXT".equals(type)
                || "MEDIUMTEXT".equals(type)
                || "LONGTEXT".equals(type)
                || "CHARACTER VARYING".equals(type)
                || "CLOB".equals(type);
    }

    private static String canonicalType(String sqlType) {
        if (sqlType == null) return "";
        String upper = sqlType.toUpperCase().trim();

        // ENUM('a','b') and ENUM('a', 'b') must compare equal; keep quoted values intact
        if (upper.startsWith("ENUM")) {
            return normalizeEnumType(upper);
        }

        // Remove length specification for comparison
        if (upper.contains("(")) {
            upper = upper.substring(0, upper.indexOf("("));
        }

        // Normalize common type aliases
        switch (upper) {
            case "INTEGER": return "INT";
            case "BOOL": return "BOOLEAN";
            case "TINYINT": return "BOOLEAN"; // MySQL stores booleans as TINYINT(1)
            case "BIT": return "BOOLEAN";     // MySQL/MariaDB store booleans as BIT(1)
            default: return upper;
        }
    }

    /**
     * Drops whitespace outside single-quoted ENUM labels so spacing around commas
     * does not create false TYPE mismatches during reconciliation.
     */
    static String normalizeEnumType(String sqlType) {
        StringBuilder normalized = new StringBuilder(sqlType.length());
        boolean inQuotes = false;

        for (int i = 0; i < sqlType.length(); i++) {
            char c = sqlType.charAt(i);

            if (c == '\'') {
                normalized.append(c);
                if (inQuotes && i + 1 < sqlType.length() && sqlType.charAt(i + 1) == '\'') {
                    normalized.append('\'');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
                continue;
            }

            if (!inQuotes && Character.isWhitespace(c)) {
                continue;
            }

            normalized.append(c);
        }

        return normalized.toString();
    }





    

    

}
