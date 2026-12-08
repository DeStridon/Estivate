package com.estivate.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A quoted annotation default must match the value MySQL reports back,
 * or the next reconciliation proposes the same column change again.
 */
public class DefaultValueComparisonTest {

	@Test
	public void quotedStringDefaultMatchesUnquotedDatabaseValue() {
		assertTrue(DatabaseColumn.sameDefault("'ELIGIBLE'", "ELIGIBLE", "VARCHAR", "VARCHAR"));
		assertTrue(DatabaseColumn.sameDefault("''", "", "VARCHAR", "VARCHAR"));
		assertTrue(DatabaseColumn.sameDefault("'O''Brien'", "O'Brien", "VARCHAR", "VARCHAR"));
	}

	@Test
	public void differentStringDefaultsStayDifferent() {
		assertFalse(DatabaseColumn.sameDefault("'ELIGIBLE'", "OTHER", "VARCHAR", "VARCHAR"));
	}

	@Test
	public void bitDefaultsMatchBooleanWords() {
		assertTrue(DatabaseColumn.sameDefault("b'1'", "true", "BIT", "BIT"));
		assertTrue(DatabaseColumn.sameDefault("0", "false", "BIT", "TINYINT"));
		assertTrue(DatabaseColumn.sameDefault("false", "0", "BOOLEAN", "BIT"));
	}

	@Test
	public void numericDefaultsStayNumeric() {
		assertTrue(DatabaseColumn.sameDefault("0", "0", "INT", "INT"));
		assertFalse(DatabaseColumn.sameDefault("0", "1", "INT", "INT"));
		assertFalse(DatabaseColumn.sameDefault("0", "false", "INT", "INT"));
	}

	@Test
	public void nullAndFunctionDefaults() {
		assertTrue(DatabaseColumn.sameDefault(null, null, "VARCHAR", "VARCHAR"));
		assertTrue(DatabaseColumn.sameDefault("CURRENT_TIMESTAMP", "CURRENT_TIMESTAMP", "DATETIME", "DATETIME"));
		assertFalse(DatabaseColumn.sameDefault("CURRENT_TIMESTAMP", "NOW()", "DATETIME", "DATETIME"));
	}

	@Test
	public void sqlDefaultLiteralQuotesBareStrings() {
		assertEquals("'ELIGIBLE'", DatabaseColumn.sqlDefaultLiteral("ELIGIBLE", "ENUM('ELIGIBLE')"));
		assertEquals("'Europe/Paris'", DatabaseColumn.sqlDefaultLiteral("Europe/Paris", "VARCHAR"));
		assertEquals("'ELIGIBLE'", DatabaseColumn.sqlDefaultLiteral("'ELIGIBLE'", "VARCHAR"));
		assertEquals("0", DatabaseColumn.sqlDefaultLiteral("0", "INT"));
		assertEquals("false", DatabaseColumn.sqlDefaultLiteral("false", "BIT"));
		assertEquals("CURRENT_TIMESTAMP", DatabaseColumn.sqlDefaultLiteral("CURRENT_TIMESTAMP", "DATETIME"));
	}

}
