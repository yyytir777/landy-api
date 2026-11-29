package com.landy.usecases.rental.contact.application.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "type",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = TenantContactItem.class, name = "TENANT"),
    @JsonSubTypes.Type(value = ManagementContactItem.class, name = "MANAGEMENT")
})
public sealed interface ContactItem permits TenantContactItem, ManagementContactItem {

    String type();

    String name();

    String phone();

    List<Long> propertyIds();
}
