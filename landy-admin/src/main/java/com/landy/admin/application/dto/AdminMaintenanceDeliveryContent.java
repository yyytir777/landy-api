package com.landy.admin.application.dto;

import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceTiming;

public record AdminMaintenanceDeliveryContent(
        AdminMaintenanceCategory category, String description, AdminMaintenanceTiming preferredTiming) {}
