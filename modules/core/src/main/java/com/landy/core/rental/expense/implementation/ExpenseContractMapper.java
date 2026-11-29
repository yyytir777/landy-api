package com.landy.core.rental.expense.implementation;

import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.ExpenseScope;
import com.landy.core.rental.expense.domain.type.ExpenseType;
import com.landy.core.rental.expense.domain.type.RecurrenceFrequency;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

public final class ExpenseContractMapper {

    private ExpenseContractMapper() {}

    public static ExpenseCategory toDomain(ExternalExpenseCategory value) {
        if (value == null) return null;
        return switch (value) {
            case UTILITIES -> ExpenseCategory.UTILITIES;
            case INSURANCE -> ExpenseCategory.INSURANCE;
            case BROKERAGE_FEE -> ExpenseCategory.BROKERAGE_FEE;
            case LOAN_INTEREST -> ExpenseCategory.LOAN_INTEREST;
            case REPAIR_MAINTENANCE -> ExpenseCategory.REPAIR_MAINTENANCE;
            case CLEANING -> ExpenseCategory.CLEANING;
            case TAX -> ExpenseCategory.TAX;
            case OTHER -> ExpenseCategory.OTHER;
        };
    }

    public static ExternalExpenseCategory toContract(ExpenseCategory value) {
        if (value == null) return null;
        return switch (value) {
            case UTILITIES -> ExternalExpenseCategory.UTILITIES;
            case INSURANCE -> ExternalExpenseCategory.INSURANCE;
            case BROKERAGE_FEE -> ExternalExpenseCategory.BROKERAGE_FEE;
            case LOAN_INTEREST -> ExternalExpenseCategory.LOAN_INTEREST;
            case REPAIR_MAINTENANCE -> ExternalExpenseCategory.REPAIR_MAINTENANCE;
            case CLEANING -> ExternalExpenseCategory.CLEANING;
            case TAX -> ExternalExpenseCategory.TAX;
            case OTHER -> ExternalExpenseCategory.OTHER;
        };
    }

    public static ExpenseScope toDomain(ExternalExpenseScope value) {
        if (value == null) return null;
        return switch (value) {
            case THIS_OCCURRENCE -> ExpenseScope.THIS_OCCURRENCE;
            case THIS_AND_FUTURE -> ExpenseScope.THIS_AND_FUTURE;
        };
    }

    public static ExpenseType toDomain(ExternalExpenseType value) {
        if (value == null) return null;
        return switch (value) {
            case ONCE -> ExpenseType.ONCE;
            case RECURRING -> ExpenseType.RECURRING;
        };
    }

    public static ExternalExpenseType toContract(ExpenseType value) {
        if (value == null) return null;
        return switch (value) {
            case ONCE -> ExternalExpenseType.ONCE;
            case RECURRING -> ExternalExpenseType.RECURRING;
        };
    }

    public static RecurrenceFrequency toDomain(ExternalRecurrenceFrequency value) {
        if (value == null) return null;
        return switch (value) {
            case DAILY -> RecurrenceFrequency.DAILY;
            case WEEKLY -> RecurrenceFrequency.WEEKLY;
            case MONTHLY -> RecurrenceFrequency.MONTHLY;
            case YEARLY -> RecurrenceFrequency.YEARLY;
        };
    }

    public static ExternalRecurrenceFrequency toContract(RecurrenceFrequency value) {
        if (value == null) return null;
        return switch (value) {
            case DAILY -> ExternalRecurrenceFrequency.DAILY;
            case WEEKLY -> ExternalRecurrenceFrequency.WEEKLY;
            case MONTHLY -> ExternalRecurrenceFrequency.MONTHLY;
            case YEARLY -> ExternalRecurrenceFrequency.YEARLY;
        };
    }
}
