package com.estivate.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * MySQL often stores ENUM('a','b') while annotations may write ENUM('a', 'b').
 * Reconciliation must treat those as the same column type.
 */
public class EnumColumnTypeMatchingTest {

	@Test
	public void enumTypesMatchDespiteSpacesAfterCommas() {
		DatabaseColumn compact = DatabaseColumn.builder().name("status").type("ENUM('a','b')").build();
		DatabaseColumn spaced = DatabaseColumn.builder().name("status").type("ENUM('a', 'b')").build();

		assertTrue(compact.typeMatches(spaced.getType()));
		assertTrue(spaced.typeMatches(compact.getType()));
		assertTrue(compact.equalsIgnoringNullable(spaced));
	}

	@Test
	public void enumTypesMatchDespiteSpacesAroundParensAndCommas() {
		DatabaseColumn left = DatabaseColumn.builder().type("ENUM('ELIGIBLE','SUPPRESSED')").build();
		DatabaseColumn right = DatabaseColumn.builder().type("ENUM( 'ELIGIBLE' , 'SUPPRESSED' )").build();

		assertTrue(left.typeMatches(right.getType()));
	}

	@Test
	public void enumTypesMatchCaseInsensitively() {
		DatabaseColumn left = DatabaseColumn.builder().type("enum('Active','Inactive')").build();
		DatabaseColumn right = DatabaseColumn.builder().type("ENUM('ACTIVE', 'INACTIVE')").build();

		assertTrue(left.typeMatches(right.getType()));
	}

	@Test
	public void enumTypesKeepSpacesInsideQuotedLabels() {
		assertEquals("ENUM('A B','C')", DatabaseColumn.normalizeEnumType("ENUM('A B', 'C')"));
		assertFalse(DatabaseColumn.builder().type("ENUM('A B','C')").build()
				.typeMatches("ENUM('AB','C')"));
	}

	@Test
	public void differentEnumMembersStillDiffer() {
		DatabaseColumn left = DatabaseColumn.builder().type("ENUM('a','b')").build();

		assertFalse(left.typeMatches("ENUM('a','c')"));
		assertFalse(left.typeMatches("ENUM('a','b','c')"));
	}

	@Test
	public void escapedQuotesInsideEnumLabelsArePreserved() {
		assertEquals("ENUM('O''BRIEN','OTHER')", DatabaseColumn.normalizeEnumType("ENUM('O''Brien', 'Other')".toUpperCase()));
		assertTrue(DatabaseColumn.builder().type("ENUM('O''Brien','Other')").build()
				.typeMatches("ENUM('O''Brien', 'Other')"));
	}

}
