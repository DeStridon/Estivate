package com.estivate.result;

import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.lang3.StringUtils;

import com.estivate.Entity;
import com.estivate.Estivate;
import com.estivate.context.Context;
import com.estivate.query.Attribute;
import com.estivate.query.Projection;
import com.estivate.query.Projection.IdentityFunction;
import com.estivate.query.SelectQuery;
import com.estivate.result.IMapper.DateMapper;
import com.estivate.util.EstivateException;
import com.estivate.util.EntityMetaCache;
import com.estivate.util.EntityMetaCache.FieldBinding;
import com.estivate.util.FieldUtils;
import com.estivate.util.ReflectionUtils;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class EntityMapper<U> {

	// Entity side
	final Entity<U> entity;

	final EntityMetaCache entityClassMeta;

	List<ColumnMapping> columnMappings = new ArrayList<>();
	/** Indexes into {@link #columnMappings} that have a field mapping (primitive array for hot path). */
	int[] columnMappingIndexes = new int[0];

	List<EntityMapping> entityMappings = new ArrayList<>();
	List<NestedAttributeMapping> nestedAttributeMappings = new ArrayList<>();
	List<NestedMapMapping> nestedMapMappings = new ArrayList<>();
	
	// Result side

	
	final Context context;

	final SelectQuery<?> query;


	@SneakyThrows
	public EntityMapper(Context context, SelectQuery<?> query, Entity<U> entity, boolean tracePerformances) {
	
		this.context = context;
		this.entity = entity;
		this.query = query;

		entityClassMeta = EntityMetaCache.of(entity.entity);

		// Get Fields
		columnMappings = getColumnMappings(query, entity);
		List<Integer> indexes = new ArrayList<>();
		for(int i = 0; i < columnMappings.size(); i++) {
			if(columnMappings.get(i) != null) {
				indexes.add(i);
			}
		}
		columnMappingIndexes = new int[indexes.size()];
		for(int i = 0; i < indexes.size(); i++) {
			columnMappingIndexes[i] = indexes.get(i);
		}

		// Entity Mappings
		entityMappings = getEntityMappings(query, entity);
		nestedAttributeMappings = getNestedAttributeMappings(query, entity);
		nestedMapMappings = getNestedMapMappings(query, entity);

	}

	public EntityMapper(Context context, SelectQuery<?> query, Entity<U> entity) {
		this(context, query, entity, false);
	}

	public U map(String[] row) {
		return map(row, null);
	}

	@SneakyThrows
	public U map(String[] row, U obj) {

		// if all row values are null for columnMapping, return null
		boolean allNull = true;
		for(int index : columnMappingIndexes) {
			if(row[index] != null) {
				allNull = false;
				break;
			}
		}
		if(allNull) {
			return null;
		}

		if(obj == null) {
			if(entityClassMeta.isRecord()) {
				// Nested lists are seeded as mutable ArrayLists in the canonical ctor;
				// nested singles are mapped below before construction.
				obj = mapRecordFromStrings(row);
			}
			else {
				obj = entityClassMeta.newInstance();
				for (int i = 0; i < row.length; i++) {
					if (i >= columnMappings.size() || columnMappings.get(i) == null) {
						continue;
					}
					ColumnMapping columnMapping = columnMappings.get(i);
					Field field = columnMapping.getField();
					if (field != null) {
						setGeneratedField(entity, field, obj, row[i], columnMapping.getTransformer());
					}
				}
				entityClassMeta.invokePostLoad(obj);
			}
		}

		mapNestedEntities(row, obj);
		mapNestedAttributes(row, obj);
		mapNestedMaps(row, obj);

		return obj;
	}

	/**
	 * Maps one JDBC row directly into an entity (typed getters, no {@code String[]} buffer).
	 */
	@SneakyThrows
	public U map(ResultSet resultSet) {
		boolean allNull = true;
		Object[] values = new Object[columnMappings.size()];
		for(int index : columnMappingIndexes) {
			ColumnMapping columnMapping = columnMappings.get(index);
			Object value = readTyped(resultSet, index + 1, columnMapping.getField());
			values[index] = value;
			if(value != null) {
				allNull = false;
			}
		}
		if(allNull) {
			return null;
		}

		if(entityClassMeta.isRecord()) {
			U obj = mapRecordFromTypedValues(values, resultSet);
			return obj;
		}

		U obj = entityClassMeta.newInstance();
		for(int index : columnMappingIndexes) {
			ColumnMapping columnMapping = columnMappings.get(index);
			Field field = columnMapping.getField();
			Object value = values[index];
			if(field == null) {
				continue;
			}
			if(columnMapping.getTransformer() != null && !(columnMapping.getTransformer() instanceof IdentityFunction)) {
				@SuppressWarnings("unchecked")
				Function<Object, Object> transformer = (Function<Object, Object>) columnMapping.getTransformer();
				value = transformer.apply(value);
			}
			if(value != null) {
				field.set(obj, value);
			}
		}
		entityClassMeta.invokePostLoad(obj);

		for(EntityMapping entityMapping : entityMappings) {
			Object subObj = entityMapping.getEntityMapper().map(resultSet);
			applyNested(obj, entityMapping, subObj);
		}
		mapNestedAttributesFromResultSet(resultSet, obj);
		mapNestedMapsFromResultSet(resultSet, obj);
		return obj;
	}

	// TODO : see how to merge that code with the one for regular classes
	@SneakyThrows
	private U mapRecordFromStrings(String[] row) {
		java.util.Map<Field, Object> byField = new java.util.IdentityHashMap<>();
		for(int i = 0; i < row.length; i++) {
			if(i >= columnMappings.size() || columnMappings.get(i) == null) {
				continue;
			}
			ColumnMapping columnMapping = columnMappings.get(i);
			Field field = columnMapping.getField();
			if(field == null) {
				continue;
			}
			Object convertedValue = convertValue(field, row[i]);
			if(columnMapping.getTransformer() != null && !(columnMapping.getTransformer() instanceof IdentityFunction)) {
				@SuppressWarnings("unchecked")
				Function<Object, Object> transformer = (Function<Object, Object>) columnMapping.getTransformer();
				convertedValue = transformer.apply(convertedValue);
			}
			byField.put(field, convertedValue);
		}
		// Single nested components must be ctor args (final); lists get a mutable ArrayList to fill later.
		for(EntityMapping entityMapping : entityMappings) {
			Field nestedField = entityMapping.getField();
			if(isNestedList(nestedField)) {
				continue;
			}
			Object subObj = entityMapping.getEntityMapper().map(row, null);
			byField.put(nestedField, subObj);
		}
		return instantiateRecord(byField);
	}

	@SneakyThrows
	private U mapRecordFromTypedValues(Object[] values, ResultSet resultSet) {
		java.util.Map<Field, Object> byField = new java.util.IdentityHashMap<>();
		for(int index : columnMappingIndexes) {
			ColumnMapping columnMapping = columnMappings.get(index);
			Field field = columnMapping.getField();
			if(field == null) {
				continue;
			}
			Object value = values[index];
			if(columnMapping.getTransformer() != null && !(columnMapping.getTransformer() instanceof IdentityFunction)) {
				@SuppressWarnings("unchecked")
				Function<Object, Object> transformer = (Function<Object, Object>) columnMapping.getTransformer();
				value = transformer.apply(value);
			}
			byField.put(field, value);
		}
		for(EntityMapping entityMapping : entityMappings) {
			Field nestedField = entityMapping.getField();
			if(isNestedList(nestedField)) {
				continue;
			}
			byField.put(nestedField, entityMapping.getEntityMapper().map(resultSet));
		}
		U obj = instantiateRecord(byField);
		for(EntityMapping entityMapping : entityMappings) {
			if(!isNestedList(entityMapping.getField())) {
				continue;
			}
			Object subObj = entityMapping.getEntityMapper().map(resultSet);
			applyNested(obj, entityMapping, subObj);
		}
		mapNestedAttributesFromResultSet(resultSet, obj);
		mapNestedMapsFromResultSet(resultSet, obj);
		return obj;
	}

	private U instantiateRecord(java.util.Map<Field, Object> byField) {
		for(EntityMapping entityMapping : entityMappings) {
			Field nestedField = entityMapping.getField();
			if(isNestedList(nestedField) && byField.get(nestedField) == null) {
				byField.put(nestedField, newCollection(nestedField));
			}
		}
		for(NestedAttributeMapping nestedAttributeMapping : nestedAttributeMappings) {
			Field nestedField = nestedAttributeMapping.getField();
			if(byField.get(nestedField) == null) {
				byField.put(nestedField, newCollection(nestedField));
			}
		}
		for(NestedMapMapping nestedMapMapping : nestedMapMappings) {
			Field nestedField = nestedMapMapping.getField();
			if(byField.get(nestedField) == null) {
				byField.put(nestedField, new LinkedHashMap<>());
			}
		}
		List<Field> components = entityClassMeta.getRecordComponentFields();
		Object[] args = new Object[components.size()];
		for(int i = 0; i < components.size(); i++) {
			args[i] = byField.get(components.get(i));
		}
		U obj = entityClassMeta.newRecordInstance(args);
		entityClassMeta.invokePostLoad(obj);
		return obj;
	}

	private static boolean isNestedList(Field field) {
		return field != null && field.getType().isAssignableFrom(List.class);
	}

	private static boolean isCollectionField(Field field) {
		return field != null && Collection.class.isAssignableFrom(field.getType());
	}

	private static boolean isMapField(Field field) {
		return field != null && Map.class.isAssignableFrom(field.getType());
	}

	private static Collection<Object> newCollection(Field field) {
		if(Set.class.isAssignableFrom(field.getType())) {
			return new LinkedHashSet<>();
		}
		return new ArrayList<>();
	}

	@SneakyThrows
	private void mapNestedEntities(String[] row, U obj) {
		for(EntityMapping entityMapping : entityMappings) {
			// Record singles are already bound in the canonical constructor.
			if(entityClassMeta.isRecord() && !isNestedList(entityMapping.getField())) {
				continue;
			}
			Object subObj = entityMapping.getEntityMapper().map(row, null);
			applyNested(obj, entityMapping, subObj);
		}
	}

	@SneakyThrows
	private void mapNestedAttributes(String[] row, U obj) {
		for(NestedAttributeMapping nestedAttributeMapping : nestedAttributeMappings) {
			int index = nestedAttributeMapping.getSelectIndex();
			if(index < 0 || index >= row.length) {
				continue;
			}
			Object value = convertValue(nestedAttributeMapping.getSourceField(), row[index]);
			applyNestedAttribute(obj, nestedAttributeMapping, value);
		}
	}

	@SneakyThrows
	private void mapNestedAttributesFromResultSet(ResultSet resultSet, U obj) {
		for(NestedAttributeMapping nestedAttributeMapping : nestedAttributeMappings) {
			int index = nestedAttributeMapping.getSelectIndex();
			if(index < 0) {
				continue;
			}
			Object value = readTyped(resultSet, index + 1, nestedAttributeMapping.getSourceField());
			applyNestedAttribute(obj, nestedAttributeMapping, value);
		}
	}

	@SneakyThrows
	@SuppressWarnings("unchecked")
	private void applyNested(U obj, EntityMapping entityMapping, Object subObj) {
		if(isNestedList(entityMapping.getField())) {
			List<Object> list = (List<Object>) entityMapping.getField().get(obj);
			if(list == null) {
				if(entityClassMeta.isRecord()) {
					throw new IllegalStateException(
						"Record nested List '" + entityMapping.getField().getName()
							+ "' was null; it must be seeded in the canonical constructor");
				}
				list = new ArrayList<>();
				entityMapping.getField().set(obj, list);
			}
			if(subObj != null) {
				list.add(subObj);
			}
		}
		else if(!entityClassMeta.isRecord() && subObj != null) {
			entityMapping.getField().set(obj, subObj);
		}
	}

	@SneakyThrows
	@SuppressWarnings("unchecked")
	private void applyNestedAttribute(U obj, NestedAttributeMapping nestedAttributeMapping, Object value) {
		if(value == null) {
			return;
		}
		Collection<Object> collection = (Collection<Object>) nestedAttributeMapping.getField().get(obj);
		if(collection == null) {
			if(entityClassMeta.isRecord()) {
				throw new IllegalStateException(
					"Record nested attribute collection '" + nestedAttributeMapping.getField().getName()
						+ "' was null; it must be seeded in the canonical constructor");
			}
			collection = newCollection(nestedAttributeMapping.getField());
			nestedAttributeMapping.getField().set(obj, collection);
		}
		collection.add(value);
	}

	@SneakyThrows
	private void mapNestedMaps(String[] row, U obj) {
		for(NestedMapMapping nestedMapMapping : nestedMapMappings) {
			int keyIndex = nestedMapMapping.getKeySelectIndex();
			int valueIndex = nestedMapMapping.getValueSelectIndex();
			if(keyIndex < 0 || keyIndex >= row.length || valueIndex < 0 || valueIndex >= row.length) {
				continue;
			}
			Object key = convertValue(nestedMapMapping.getKeySourceField(), row[keyIndex]);
			Object value = convertValue(nestedMapMapping.getValueSourceField(), row[valueIndex]);
			applyNestedMap(obj, nestedMapMapping, key, value);
		}
	}

	@SneakyThrows
	private void mapNestedMapsFromResultSet(ResultSet resultSet, U obj) {
		for(NestedMapMapping nestedMapMapping : nestedMapMappings) {
			int keyIndex = nestedMapMapping.getKeySelectIndex();
			int valueIndex = nestedMapMapping.getValueSelectIndex();
			if(keyIndex < 0 || valueIndex < 0) {
				continue;
			}
			Object key = readTyped(resultSet, keyIndex + 1, nestedMapMapping.getKeySourceField());
			Object value = readTyped(resultSet, valueIndex + 1, nestedMapMapping.getValueSourceField());
			applyNestedMap(obj, nestedMapMapping, key, value);
		}
	}

	@SneakyThrows
	@SuppressWarnings("unchecked")
	private void applyNestedMap(U obj, NestedMapMapping nestedMapMapping, Object key, Object value) {
		if(key == null) {
			return;
		}
		Map<Object, Object> map = (Map<Object, Object>) nestedMapMapping.getField().get(obj);
		if(map == null) {
			if(entityClassMeta.isRecord()) {
				throw new IllegalStateException(
					"Record nested map '" + nestedMapMapping.getField().getName()
						+ "' was null; it must be seeded in the canonical constructor");
			}
			map = new LinkedHashMap<>();
			nestedMapMapping.getField().set(obj, map);
		}
		map.put(key, value);
	}

	@SneakyThrows
	private Object readTyped(ResultSet resultSet, int index, Field field) throws SQLException {
		if(field == null) {
			return null;
		}

		return readTyped(resultSet, index, field, field.getType());
	}

	/**
	 * @param destinationType type of the field that receives the value.
	 *        {@code @Projection.Attribute} keeps this as the projection field type
	 *        and follows {@code field} to the source entity attribute for conversion.
	 */
	private Object readTyped(ResultSet resultSet, int index, Field field, Class<?> destinationType) throws SQLException {
		if(field == null) {
			return null;
		}

		Projection.Attribute projectionAttribute = field.getDeclaredAnnotation(Projection.Attribute.class);
		if(projectionAttribute != null) {
			Field mappingField = EntityMetaCache.findField(projectionAttribute.entity(), projectionAttribute.attribute());
			return readTyped(resultSet, index, mappingField, destinationType);
		}

		FieldBinding binding = entityClassMeta.getFieldBinding(field);
		if(binding == null) {
			binding = EntityMetaCache.fieldBinding(field);
		}
		if(binding != null && binding.hasConverter()) {
			Object raw = readConverterDatabaseValue(resultSet, index, binding.getConvertDatabaseType());
			return binding.toEntityAttribute(raw);
		}

		Class<?> type = field.getType();
		Class<?> targetType = destinationType != null ? destinationType : type;

		if(type.isEnum()) {
			String raw = resultSet.getString(index);
			if(raw == null || resultSet.wasNull()) {
				return null;
			}
			FieldBinding enumBinding = binding;
			if(enumBinding != null && enumBinding.getEnumMode() == FieldBinding.EnumMode.ORDINAL) {
				int ordinal = Integer.parseInt(raw);
				return type.getEnumConstants()[ordinal];
			}
			return enumValueOf(type, raw);
		}

		if(type == String.class) {
			return resultSet.getString(index);
		}
		if(type == short.class || type == Short.class) {
			short value = resultSet.getShort(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Short.valueOf((short) 0) : null;
			}
			return value;
		}
		if(type == int.class || type == Integer.class) {
			int value = resultSet.getInt(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Integer.valueOf(0) : null;
			}
			return value;
		}
		if(type == long.class || type == Long.class) {
			long value = resultSet.getLong(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Long.valueOf(0L) : null;
			}
			return value;
		}
		if(type == float.class || type == Float.class) {
			float value = resultSet.getFloat(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Float.valueOf(0f) : null;
			}
			return value;
		}
		if(type == double.class || type == Double.class) {
			double value = resultSet.getDouble(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Double.valueOf(0d) : null;
			}
			return value;
		}
		if(type == BigDecimal.class) {
			return resultSet.getBigDecimal(index);
		}
		if(type == boolean.class || type == Boolean.class) {
			boolean value = resultSet.getBoolean(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Boolean.FALSE : null;
			}
			return value;
		}
		if(type == Byte.class || type == byte.class) {
			byte value = resultSet.getByte(index);
			if(resultSet.wasNull()) {
				return targetType.isPrimitive() ? Byte.valueOf((byte) 0) : null;
			}
			return value;
		}
		if(type == Character.class || type == char.class) {
			String value = resultSet.getString(index);
			if(value == null || value.isEmpty()) {
				return targetType.isPrimitive() ? '\0' : null;
			}
			return value.charAt(0);
		}
		if(type == Date.class) {
			Timestamp timestamp = resultSet.getTimestamp(index);
			return timestamp == null ? null : new Date(timestamp.getTime());
		}
		if(type == LocalDateTime.class) {
			Timestamp timestamp = resultSet.getTimestamp(index);
			return timestamp == null ? null : timestamp.toLocalDateTime();
		}
		if(type == LocalDate.class) {
			java.sql.Date date = resultSet.getDate(index);
			return date == null ? null : date.toLocalDate();
		}
		if(type == Instant.class) {
			Timestamp timestamp = resultSet.getTimestamp(index);
			return timestamp == null ? null : timestamp.toInstant();
		}

		return resultSet.getObject(index);
	}

	/**
	 * Reads a JDBC value with the Java type declared as the AttributeConverter database type.
	 * Drivers may return {@code byte[]} for JSON/CLOB columns even when the converter expects {@link String}.
	 */
	private static Object readConverterDatabaseValue(ResultSet resultSet, int index, Class<?> convertDatabaseType) throws SQLException {
		if(convertDatabaseType == null || convertDatabaseType == String.class) {
			return resultSet.getString(index);
		}
		if(convertDatabaseType == Integer.class || convertDatabaseType == int.class) {
			int value = resultSet.getInt(index);
			return resultSet.wasNull() ? null : value;
		}
		if(convertDatabaseType == Long.class || convertDatabaseType == long.class) {
			long value = resultSet.getLong(index);
			return resultSet.wasNull() ? null : value;
		}
		if(convertDatabaseType == Boolean.class || convertDatabaseType == boolean.class) {
			boolean value = resultSet.getBoolean(index);
			return resultSet.wasNull() ? null : value;
		}
		if(convertDatabaseType == byte[].class) {
			return resultSet.getBytes(index);
		}
		return resultSet.getObject(index);
	}

	@SneakyThrows
	public U map(Map<String, String> arguments) {

		U obj = entityClassMeta.newInstance();

		Class<?> currentClass = entity.entity;
		while (currentClass != Object.class) {

			Set<Field> fields = EntityMetaCache.of(currentClass).getFields();
			for (Field field : fields) {
				String columnName = fieldToColumnName(entity, field);
				String value = arguments.get(columnName);
				setGeneratedField(entity, field, obj, value);
			}

			currentClass = currentClass.getSuperclass();

		}

		EntityMetaCache.of(obj.getClass()).invokePostLoad(obj);

		return obj;

	}

	// can this method be used for several entities ?
	public String fieldToColumnName(Entity<?> entity, Field field) {
		
		Projection.Attribute attributeAnnotation = field.getDeclaredAnnotation(Projection.Attribute.class);
		if (attributeAnnotation != null) {
			return getColumnNameFromAnnotation(attributeAnnotation.entity(), attributeAnnotation.entityAlias(), attributeAnnotation.attribute(), attributeAnnotation.alias());
		}

		Projection.Count countAnnotation = field.getDeclaredAnnotation(Projection.Count.class);
		if (countAnnotation != null) {
			return getColumnNameFromAnnotation(countAnnotation.entity(), countAnnotation.entityAlias(), countAnnotation.attribute(), countAnnotation.alias());
		}

		Projection.Sum sumAnnotation = field.getDeclaredAnnotation(Projection.Sum.class);
		if (sumAnnotation != null) {
			return getColumnNameFromAnnotation(sumAnnotation.entity(), sumAnnotation.entityAlias(), sumAnnotation.attribute(), sumAnnotation.alias());
		}

		Projection.Min minAnnotation = field.getDeclaredAnnotation(Projection.Min.class);
		if (minAnnotation != null) {
			return getColumnNameFromAnnotation(minAnnotation.entity(), minAnnotation.entityAlias(), minAnnotation.attribute(), minAnnotation.alias());
		}

		Projection.Max maxAnnotation = field.getDeclaredAnnotation(Projection.Max.class);
		if (maxAnnotation != null) {
			return getColumnNameFromAnnotation(maxAnnotation.entity(), maxAnnotation.entityAlias(), maxAnnotation.attribute(), maxAnnotation.alias());
		}

		Projection.Avg avgAnnotation = field.getDeclaredAnnotation(Projection.Avg.class);
		if (avgAnnotation != null) {
			return getColumnNameFromAnnotation(avgAnnotation.entity(), avgAnnotation.entityAlias(), avgAnnotation.attribute(), avgAnnotation.alias());
		}

		Projection.IsNull isNullAnnotation = field.getDeclaredAnnotation(Projection.IsNull.class);
		if (isNullAnnotation != null) {
			return getColumnNameFromAnnotation(isNullAnnotation.entity(), isNullAnnotation.entityAlias(), isNullAnnotation.attribute(), isNullAnnotation.alias());
		}
		Projection.IsNotNull isNotNullAnnotation = field.getDeclaredAnnotation(Projection.IsNotNull.class);
		if (isNotNullAnnotation != null) {
			return getColumnNameFromAnnotation(isNotNullAnnotation.entity(), isNotNullAnnotation.entityAlias(), isNotNullAnnotation.attribute(), isNotNullAnnotation.alias());
		}

		Projection.Function functionAnnotation = field.getDeclaredAnnotation(Projection.Function.class);
		if (functionAnnotation != null) {
			return getColumnNameFromAnnotation(functionAnnotation.entity(), functionAnnotation.entityAlias(), functionAnnotation.attribute(), functionAnnotation.alias());
		}
		
		return context.nameMapper.toEntityNameAttribute(entity, field.getName());
		
	}



	/**
	 * Common logic to get column name from annotations with entity, attribute, and
	 * alias
	 */
	private String getColumnNameFromAnnotation(Class<?> entityClass, String entityAlias, String attribute, String alias) {
		// If alias is not null and not empty, use it directly
		if (alias != null && !alias.isEmpty()) {
			return context.nameMapper.mapEntityField(alias);
		}

		// If alias is null or empty, find the corresponding field in the entity and use
		// its mapped name
		Field mappingField = EntityMetaCache.of(entityClass).getFields().stream().filter(x -> x.getName().equals(attribute))
				.findFirst().orElse(null);

		if (mappingField == null) {
			log.error("Field " + attribute + " not found in entity " + entityClass);
			return null;
		}

		return fieldToColumnName(Estivate.entity(entityClass, entityAlias), mappingField);
	}

	public void setGeneratedField(Entity<?> entity, Field field, U obj, String value) throws EstivateException {
		setGeneratedField(entity, field, obj, value, null);
	}

	public void setGeneratedField(Entity<?> entity, Field field, U obj, String value, Function<?, ?> transformer) throws EstivateException {
        try {
			Object convertedValue = convertValue(field, value);
			if(transformer != null && !(transformer instanceof IdentityFunction)) {
				convertedValue = ((Function<Object, Object>) transformer).apply(convertedValue);
			}
			if(convertedValue != null) {
				field.set(obj, convertedValue);
			}
        }
        catch(Throwable e) {
            log.error("Impossible to map Entity="+entity.toString()+ ", Field="+field.getName()+", Value="+value+", Object="+obj.toString(), e);
            throw new EstivateException("Impossible to map Entity="+entity.toString()+ ", Field="+field.getName()+", Value="+value+", Object="+obj.toString(), e);
        }
    }

	@SneakyThrows
	private Object convertValue(Field field, String value) {
		
		if(field == null) {
			return null;
		}

		 // @Projection.Attribute
		 if(field.getDeclaredAnnotation(Projection.Attribute.class) != null) {
		 	Projection.Attribute annotation = field.getDeclaredAnnotation(Projection.Attribute.class);
		 	Field mappingField = EntityMetaCache.findField(annotation.entity(), annotation.attribute());
		 	return convertValue(mappingField, value);
		 }

		FieldBinding binding = EntityMetaCache.fieldBinding(field);
		// @Convert — must run for null DB values too
		if(binding != null && binding.hasConverter()) {
			return binding.toEntityAttribute(value);
		}

		if(value == null) {
			return null;
		}

		Type type = field.getGenericType();

		// @Enumerated via cached FieldBinding
		if(type instanceof Class && ((Class<?>) type).isEnum() && binding != null && binding.getEnumMode() != FieldBinding.EnumMode.NONE) {
			if(binding.getEnumMode() == FieldBinding.EnumMode.STRING) {
				return enumValueOf((Class<?>) type, value);
			}
			int ordinal = Integer.parseInt(value);
			return field.getType().getEnumConstants()[ordinal];
		}

		// Classic types
		if(type == String.class) { return value; }
		if(type == short.class 	|| type == Short.class) 	{ return Short.parseShort(value); }
		if(type == int.class 	|| type == Integer.class) 	{ return Integer.parseInt(value); }
		if(type == long.class 	|| type == Long.class) 		{ return Long.parseLong(value); }
		if(type == float.class 	|| type == Float.class) 	{ return Float.parseFloat(value); }
		if(type == double.class || type == Double.class) 	{ return Double.parseDouble(value); }
		if(type == BigDecimal.class) { return new BigDecimal(value); }
		if(type == boolean.class || type == Boolean.class) { return StringUtils.equals("true", value.toLowerCase()) || StringUtils.equals("1", value); }
		if(type == Byte.class) { return Byte.parseByte(value); }
		if(type == Character.class && value.length() > 0) { return value.charAt(0); }
		
		// Date
		if(type == Date.class) {
			LocalDateTime dateTime = DateMapper.mapDate(value);
            return Date.from(dateTime.atZone(context.serverZoneId).toInstant());
        }
        else if(type == LocalDateTime.class) { return DateMapper.mapDate(value); }
        else if(type == LocalDate.class) { return DateMapper.mapDate(value).toLocalDate(); }
		else if(type == Instant.class) { return DateMapper.mapDate(value).atZone(context.serverZoneId).toInstant(); }
        
		log.error("This type is not mapped yet : "+type);
		return null;

	}
	
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ColumnMapping {
		Attribute attribute;
		Field field;
		Function<?, ?> transformer;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class EntityMapping {
		Field field;
		EntityMapper<?> entityMapper;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class NestedAttributeMapping {
		Field field;
		Field sourceField;
		Attribute attribute;
		int selectIndex;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class NestedMapMapping {
		Field field;
		Field keySourceField;
		Field valueSourceField;
		Attribute keyAttribute;
		Attribute valueAttribute;
		int keySelectIndex;
		int valueSelectIndex;
	}


	List<ColumnMapping> getColumnMappings(SelectQuery<?> query, Entity<?> entityClass) {
		List<ColumnMapping> columnMappings = new ArrayList<>(query.getSelects().size());

		for(int i = 0; i < query.getSelects().size(); i++) {
			columnMappings.add(null);
		}

		List<String> unmappedFields = new ArrayList<>();

		for(Field field : EntityMetaCache.of(entityClass.entity).getFields()) {
			if(field.isAnnotationPresent(Projection.Nested.class)
					|| field.isAnnotationPresent(Projection.NestedAttribute.class)
					|| field.isAnnotationPresent(Projection.NestedMap.class)) {
				continue;
			}

			ColumnMapping columnMapping = getColumnMapping(context, entityClass, field);

			int index = FieldUtils.indexOf(query.getSelects(), columnMapping.getAttribute());

			if(index != -1) {
				columnMappings.set(index, columnMapping);
			} else {
				unmappedFields.add(field.getName());
			}

		}

		if(!unmappedFields.isEmpty()) {
			log.warn("In following query : " + query.toString()+", trying to map to entity : " + entityClass.toString() + ", fields missing : " + String.join(", ", unmappedFields));
		}
		return columnMappings;
	}

	List<EntityMapping> getEntityMappings(SelectQuery<?> query, Entity<?> entityClass){
		List<EntityMapping> list = new ArrayList<>();
		for(Field field : EntityMetaCache.of(entityClass.entity).getFields()) {

			if(!field.isAnnotationPresent(Projection.Nested.class)){
				continue;
			}
			EntityMapping entityMapping = new EntityMapping();
				
			// Get type in List
			if(field.getType().isAssignableFrom(List.class)) {
				Class<?> listType = ReflectionUtils.getListType(field);
				if(listType == null) {
					log.error("List type is not found for field " + field.getName());
					continue;
				}
				entityMapping.setEntityMapper(new EntityMapper<>(context, query, new Entity<>(listType)));
			}
			else {
				entityMapping.setEntityMapper(new EntityMapper<>(context, query, new Entity<>(field.getType())));
			}
			entityMapping.setField(field);
			list.add(entityMapping);
	
		}
		return list;
	}

	List<NestedAttributeMapping> getNestedAttributeMappings(SelectQuery<?> query, Entity<?> entityClass) {
		List<NestedAttributeMapping> list = new ArrayList<>();
		for(Field field : EntityMetaCache.of(entityClass.entity).getFields()) {
			Projection.NestedAttribute nestedAttribute = field.getDeclaredAnnotation(Projection.NestedAttribute.class);
			if(nestedAttribute == null) {
				continue;
			}
			if(!isCollectionField(field)) {
				log.error("@Projection.NestedAttribute requires a Collection field: " + field.getName());
				continue;
			}
			Attribute attribute = Estivate.attribute(Estivate.entity(nestedAttribute.entity(), nestedAttribute.entityAlias()), nestedAttribute.attribute(), nestedAttribute.alias());
			int index = FieldUtils.indexOf(query.getSelects(), attribute);
			if(index == -1) {
				log.warn("NestedAttribute select missing for field " + field.getName() + " (" + attribute + ")");
				continue;
			}
			Field sourceField = EntityMetaCache.findField(nestedAttribute.entity(), nestedAttribute.attribute());
			if(sourceField == null) {
				log.error("NestedAttribute source field not found: " + nestedAttribute.entity().getSimpleName() + "." + nestedAttribute.attribute());
				continue;
			}
			list.add(new NestedAttributeMapping(field, sourceField, attribute, index));
		}
		return list;
	}

	List<NestedMapMapping> getNestedMapMappings(SelectQuery<?> query, Entity<?> entityClass) {
		List<NestedMapMapping> list = new ArrayList<>();
		for(Field field : EntityMetaCache.of(entityClass.entity).getFields()) {
			Projection.NestedMap nestedMap = field.getDeclaredAnnotation(Projection.NestedMap.class);
			if(nestedMap == null) {
				continue;
			}
			if(!isMapField(field)) {
				log.error("@Projection.NestedMap requires a Map field: " + field.getName());
				continue;
			}
			Attribute keyAttribute = Estivate.attribute(Estivate.entity(nestedMap.keyEntity(), nestedMap.keyEntityAlias()), nestedMap.keyAttribute(), nestedMap.keyAlias());
			Attribute valueAttribute = Estivate.attribute(Estivate.entity(nestedMap.valueEntity(), nestedMap.valueEntityAlias()), nestedMap.valueAttribute(), nestedMap.valueAlias());
			int keyIndex = FieldUtils.indexOf(query.getSelects(), keyAttribute);
			int valueIndex = FieldUtils.indexOf(query.getSelects(), valueAttribute);
			if(keyIndex == -1 || valueIndex == -1) {
				log.warn("NestedMap select missing for field " + field.getName()
					+ " (key=" + keyAttribute + ", value=" + valueAttribute + ")");
				continue;
			}
			Field keySourceField = EntityMetaCache.findField(nestedMap.keyEntity(), nestedMap.keyAttribute());
			Field valueSourceField = EntityMetaCache.findField(nestedMap.valueEntity(), nestedMap.valueAttribute());
			if(keySourceField == null || valueSourceField == null) {
				log.error("NestedMap source field not found for " + field.getName()
					+ " (key=" + nestedMap.keyEntity().getSimpleName() + "." + nestedMap.keyAttribute()
					+ ", value=" + nestedMap.valueEntity().getSimpleName() + "." + nestedMap.valueAttribute() + ")");
				continue;
			}
			list.add(new NestedMapMapping(field, keySourceField, valueSourceField, keyAttribute, valueAttribute, keyIndex, valueIndex));
		}
		return list;
	}

	public static ColumnMapping getColumnMapping(Context context, Entity<?> entityClass, Field field) {

		Projection.Attribute attributeAnnotation = field.getDeclaredAnnotation(Projection.Attribute.class);

		if (attributeAnnotation != null) {
			Function<?, ?> transformer = Projection.createTransformer(context == null ? null : context.getObjectProvider(), attributeAnnotation, field.getName());
			return new ColumnMapping(
					Estivate.attribute(Estivate.entity(attributeAnnotation.entity(), attributeAnnotation.entityAlias()), attributeAnnotation.attribute(), attributeAnnotation.alias()),
					field,
					transformer);
		}

		Projection.Count countAnnotation = field.getDeclaredAnnotation(Projection.Count.class);
		if (countAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(countAnnotation.entity(), countAnnotation.entityAlias()), countAnnotation.attribute(), Estivate.Functions.count, countAnnotation.alias()), field, null);
		}
		
		Projection.CountDistinct countDistinctAnnotation = field.getDeclaredAnnotation(Projection.CountDistinct.class);
		if (countDistinctAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(countDistinctAnnotation.entity(), countDistinctAnnotation.entityAlias()), countDistinctAnnotation.attribute(), Estivate.Functions.countDistinct, countDistinctAnnotation.alias()), field, null);
		}

		Projection.Sum sumAnnotation = field.getDeclaredAnnotation(Projection.Sum.class);
		if (sumAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(sumAnnotation.entity(), sumAnnotation.entityAlias()), sumAnnotation.attribute(), Estivate.Functions.sum, sumAnnotation.alias()), field, null);
		}

		Projection.Min minAnnotation = field.getDeclaredAnnotation(Projection.Min.class);
		if (minAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(minAnnotation.entity(), minAnnotation.entityAlias()), minAnnotation.attribute(), Estivate.Functions.min, minAnnotation.alias()), field, null);
		}

		Projection.Max maxAnnotation = field.getDeclaredAnnotation(Projection.Max.class);
		if (maxAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(maxAnnotation.entity(), maxAnnotation.entityAlias()), maxAnnotation.attribute(), Estivate.Functions.max, maxAnnotation.alias()), field, null);
		}

		Projection.Avg avgAnnotation = field.getDeclaredAnnotation(Projection.Avg.class);
		if (avgAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(avgAnnotation.entity(), avgAnnotation.entityAlias()), avgAnnotation.attribute(), Estivate.Functions.avg, avgAnnotation.alias()), field, null);
		}

		Projection.IsNull isNullAnnotation = field.getDeclaredAnnotation(Projection.IsNull.class);
		if (isNullAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(isNullAnnotation.entity(), isNullAnnotation.entityAlias()), isNullAnnotation.attribute(), Estivate.Functions.isNull, isNullAnnotation.alias()), field, null);
		}
		Projection.IsNotNull isNotNullAnnotation = field.getDeclaredAnnotation(Projection.IsNotNull.class);
		if (isNotNullAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(isNotNullAnnotation.entity(), isNotNullAnnotation.entityAlias()), isNotNullAnnotation.attribute(), Estivate.Functions.isNotNull, isNotNullAnnotation.alias()), field, null);
		}

		Projection.Function functionAnnotation = field.getDeclaredAnnotation(Projection.Function.class);
		if (functionAnnotation != null) {
			return new ColumnMapping(Estivate.attribute(Estivate.entity(functionAnnotation.entity(), functionAnnotation.entityAlias()), functionAnnotation.attribute(), Estivate.function(functionAnnotation.functionPrefix(), functionAnnotation.functionSuffix()), functionAnnotation.alias()), field, null);
		}

		return new ColumnMapping(Estivate.attribute(entityClass, field.getName()), field, null);
	}

	@SuppressWarnings("unchecked")
	private static <E extends Enum<E>> Object enumValueOf(Class<?> enumType, String value) {
		return Enum.valueOf((Class<E>) enumType, value);
	}
		
}
