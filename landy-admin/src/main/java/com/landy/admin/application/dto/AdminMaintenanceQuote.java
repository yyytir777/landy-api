package com.landy.admin.application.dto;

import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.type.MaintenanceEntrySource;

public record AdminMaintenanceQuote(
        AdminMaintenanceQuoteDetail quote,
        String vendorPhone,
        Long sentByUserId,
        MaintenanceDeliveryChannel deliveryChannel,
        Long recordedByUserId,
        MaintenanceEntrySource entrySource,
        String operatorNote) {}
