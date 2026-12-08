package com.estivate.test.query.h2;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.estivate.Estivate;
import com.estivate.context.Context;
import com.estivate.index.Annotations.ColumnDefaultValue;
import com.estivate.query.CreateQuery;
import com.estivate.reconciliation.EntityColumn;
import com.estivate.test.entities.CustomerEntity;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * CREATE / ADD / MODIFY must emit a valid SQL DEFAULT even when
 * {@code @ColumnDefaultValue} carries the bare Java value ({@code ELIGIBLE}).
 */
public class CreateQueryDefaultLiteralTest {

	Context context = H2TestDatabase.getContext();

	@Test
	public void unquotedStringDefaultIsQuotedInCreateTable() {
		CreateQuery<CustomerEntity> query = Estivate.createQuery(CustomerEntity.class)
			.column(EntityColumn.builder().name("status").type("ENUM('ELIGIBLE','SUPPRESSED')").nullable(false).defaultValue("ELIGIBLE").build())
			.column(EntityColumn.builder().name("zone").type("VARCHAR").dimension(64).nullable(false).defaultValue("Europe/Paris").build());

		String sql = context.queryAsString(query);

		assertTrue(sql.contains("status ENUM('ELIGIBLE','SUPPRESSED') NOT NULL DEFAULT 'ELIGIBLE'"), sql);
		assertTrue(sql.contains("zone VARCHAR(64) NOT NULL DEFAULT 'Europe/Paris'"), sql);
	}

	@Test
	public void alreadyQuotedAndNonStringDefaultsStayValid() {
		CreateQuery<CustomerEntity> query = Estivate.createQuery(CustomerEntity.class)
			.column(EntityColumn.builder().name("label").type("VARCHAR").dimension(32).nullable(false).defaultValue("'ELIGIBLE'").build())
			.column(EntityColumn.builder().name("flag").type("BOOLEAN").nullable(false).defaultValue("false").build())
			.column(EntityColumn.builder().name("count").type("INT").nullable(false).defaultValue("0").build())
			.column(EntityColumn.builder().name("created").type("DATETIME").defaultValue("CURRENT_TIMESTAMP").build());

		String sql = context.queryAsString(query);

		assertTrue(sql.contains("label VARCHAR(32) NOT NULL DEFAULT 'ELIGIBLE'"), sql);
		assertTrue(sql.contains("flag BOOLEAN NOT NULL DEFAULT false"), sql);
		assertTrue(sql.contains("count INT NOT NULL DEFAULT 0"), sql);
		assertTrue(sql.contains("created DATETIME DEFAULT CURRENT_TIMESTAMP"), sql);
	}

	@Test
	public void createTableFullQueryQuotesAnnotationDefault() {
		CreateQuery<?> query = Estivate.Tools.createTableFullQuery(ContactWithDefault.class, context);

		String sql = context.queryAsString(query);

		assertTrue(sql.contains("DEFAULT 'ELIGIBLE'"), sql);
		context.execute(query.ifNotExists());
		assertTrue(context.showTables().stream().anyMatch(name -> name.equalsIgnoreCase("contact_with_default")));
	}

	@Data
	@Entity
	@Table(name = "contact_with_default")
	public static class ContactWithDefault {

		@Id
		long id;

		@Enumerated(EnumType.STRING)
		@ColumnDefaultValue("ELIGIBLE")
		Status status;

		public enum Status {
			ELIGIBLE,
			SUPPRESSED
		}

	}

}
