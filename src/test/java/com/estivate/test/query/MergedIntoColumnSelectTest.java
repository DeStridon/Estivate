package com.estivate.test.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.estivate.Estivate;
import com.estivate.Statement;
import com.estivate.context.MySQLContext;
import com.estivate.query.SelectQuery;
import com.mysql.cj.QueryInfo;
import com.mysql.cj.QueryReturnType;

/**
 * Connector/J 9.5.0 treats an unquoted {@code merged_into_id} as {@code SELECT ... INTO}
 * and rejects the read in {@code executeQuery()}.
 */
public class MergedIntoColumnSelectTest {

	@Test
	public void selectOfMergedIntoIdStillProducesAResultSet() {
		MySQLContext context = new MySQLContext(null);
		SelectQuery<ContactRow> query = Estivate.selectQuery(ContactRow.class);

		String sql = new Statement(context, null, query).query();

		assertTrue(sql.contains("`merged_into_id`"), sql);
		assertEquals(QueryReturnType.PRODUCES_RESULT_SET, QueryInfo.getQueryReturnType(sql, false), sql);
	}

	public static class ContactRow {

		public long id;

		public Long merged_into_id;

	}

}
