package com.estivate.test.query.h2.projection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import com.estivate.Estivate;
import com.estivate.context.Context;
import com.estivate.query.Projection;
import com.estivate.query.SelectQuery;
import com.estivate.test.entities.AbstractEntity;
import com.estivate.test.entities.CustomerEntity;
import com.estivate.test.entities.OrderEntity;
import com.estivate.test.query.h2.H2TestDatabase;

import lombok.Data;

/**
 * A missing left-joined row must stay null when the projection field is a wrapper,
 * even if the source entity attribute is a primitive.
 */
public class NullableLeftJoinProjectionTest {

	Context context = H2TestDatabase.getContext();

	@Data
	public static class CustomerOrderProjection {

		@Projection.Attribute(entity = CustomerEntity.class, attribute = AbstractEntity.Fields.id)
		private Long customerId;

		@Projection.Attribute(entity = OrderEntity.class, attribute = AbstractEntity.Fields.id)
		private Long orderId;

	}

	@Test
	public void absentLeftJoinIdStaysNull() {
		CustomerEntity customer = CustomerEntity.builder().name("no-order-" + System.nanoTime()).build();
		context.insert(customer);

		CustomerOrderProjection result = project(customer);

		assertNotNull(result);
		assertEquals(customer.getId(), result.getCustomerId());
		assertNull(result.getOrderId());
	}

	@Test
	public void presentLeftJoinIdIsMapped() {
		CustomerEntity customer = CustomerEntity.builder().name("with-order-" + System.nanoTime()).build();
		context.insert(customer);
		OrderEntity order = OrderEntity.builder().customerId(customer.getId()).build();
		context.insert(order);

		CustomerOrderProjection result = project(customer);

		assertNotNull(result);
		assertEquals(customer.getId(), result.getCustomerId());
		assertEquals(order.getId(), result.getOrderId());
	}

	private CustomerOrderProjection project(CustomerEntity customer) {
		SelectQuery<CustomerEntity> query = Estivate.selectQuery(CustomerEntity.class)
				.joinLeft(CustomerEntity.class, OrderEntity.class, AbstractEntity.Fields.id, OrderEntity.Fields.customerId)
				.selectAll(CustomerOrderProjection.class)
				.eq(CustomerEntity.class, AbstractEntity.Fields.id, customer.getId());

		return query.extractSingle(context, CustomerOrderProjection.class);
	}

}
