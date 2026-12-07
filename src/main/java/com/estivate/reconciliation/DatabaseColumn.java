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

    private static String canonicalType(String sqlType) {
        if (sqlType == null) return "";
        String upper = sqlType.toUpperCase().trim();

        // Remove length specification for comparison
        if (!upper.startsWith("ENUM") && upper.contains("(")) {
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





    

    

}
