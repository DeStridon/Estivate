package com.estivate.test.query.h2;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.estivate.Estivate;
import com.estivate.context.Context;
import com.estivate.query.AlterQuery;
import com.estivate.reconciliation.EntityColumn;
import com.estivate.test.entities.CustomerEntity;

public class AlterQueryTest {

    Context context = H2TestDatabase.getContext();

    
    @Test
    public void testAlterQuery() {
        AlterQuery<CustomerEntity> query = Estivate.alterQuery(CustomerEntity.class)
            .modifyColumn("name", EntityColumn.builder().name("name").javaType(String.class).type("VARCHAR").dimension(100).defaultValue("''").build());
        System.out.println(context.queryAsString(query));
    }

    @Test
    public void alterAppendsDefaultLiteralAsWritten() {
        AlterQuery<CustomerEntity> query = Estivate.alterQuery(CustomerEntity.class)
            .addColumn(EntityColumn.builder().name("count").type("INT").javaType(int.class).nullable(false).defaultValue("1").build())
            .modifyColumn("active", EntityColumn.builder().name("active").type("BIT").javaType(boolean.class).nullable(false).defaultValue("false").build());

        String sql = context.queryAsString(query);

        assertTrue(sql.contains("ADD COLUMN COUNT INT NOT NULL DEFAULT 1"), sql);
        assertTrue(sql.contains("MODIFY COLUMN ACTIVE BIT NOT NULL DEFAULT false"), sql);
    }

}
