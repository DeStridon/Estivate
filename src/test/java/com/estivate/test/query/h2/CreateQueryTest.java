package com.estivate.test.query.h2;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.estivate.Estivate;
import com.estivate.context.Context;
import com.estivate.query.CreateQuery;
import com.estivate.reconciliation.EntityColumn;
import com.estivate.test.entities.CustomerEntity;

public class CreateQueryTest {

	Context context = H2TestDatabase.getContext();

	@Test
	public void queryAsStringRendersCreateTable() {
		CreateQuery<CustomerEntity> query = Estivate.createQuery(CustomerEntity.class)
			.ifNotExists()
			.column(EntityColumn.builder().name("id").type("BIGINT").nullable(false).autoIncrement(true).primaryKey(true).build())
			.column(EntityColumn.builder().name("name").type("VARCHAR").dimension(100).nullable(false).defaultValue("''").build());

		String sql = context.queryAsString(query);

		assertTrue(sql.startsWith("CREATE TABLE IF NOT EXISTS CUSTOMERENTITY"), sql);
		assertTrue(sql.contains("id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY"), sql);
		assertTrue(sql.contains("name VARCHAR(100) NOT NULL DEFAULT ''"), sql);
		assertTrue(sql.trim().endsWith(")"), sql);
	}

	@Test
	public void queryAsStringAppendsDefaultLiteralAsWritten() {
		CreateQuery<CustomerEntity> query = Estivate.createQuery(CustomerEntity.class)
			.column(EntityColumn.builder().name("active").type("BIT").dimension(1).nullable(false).defaultValue("b'1'").build())
			.column(EntityColumn.builder().name("flag").type("BOOLEAN").nullable(false).defaultValue("false").build())
			.column(EntityColumn.builder().name("count").type("INT").nullable(false).defaultValue("0").build())
			.column(EntityColumn.builder().name("label").type("VARCHAR").dimension(32).nullable(false).defaultValue("'ELIGIBLE'").build())
			.column(EntityColumn.builder().name("created").type("DATETIME").defaultValue("CURRENT_TIMESTAMP").build());

		String sql = context.queryAsString(query);

		assertTrue(sql.contains("active BIT(1) NOT NULL DEFAULT b'1'"), sql);
		assertTrue(sql.contains("flag BOOLEAN NOT NULL DEFAULT false"), sql);
		assertTrue(sql.contains("count INT NOT NULL DEFAULT 0"), sql);
		assertTrue(sql.contains("label VARCHAR(32) NOT NULL DEFAULT 'ELIGIBLE'"), sql);
		assertTrue(sql.contains("created DATETIME DEFAULT CURRENT_TIMESTAMP"), sql);
	}

}
