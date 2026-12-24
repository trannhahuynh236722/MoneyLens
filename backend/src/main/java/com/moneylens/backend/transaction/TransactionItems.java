package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.TransactionItemRequest;
import com.moneylens.backend.transaction.dto.TransactionItemResponse;
import com.moneylens.backend.transaction.dto.ReceiptBreakdown;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

public final class TransactionItems {
    private static final BigDecimal MAX_PRICE = new BigDecimal("9999999999999.99");
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");

    private TransactionItems() {}

    public static List<TransactionItemResponse> normalize(List<TransactionItemRequest> items) {
        if (items == null || items.isEmpty()) return List.of();
        if (items.size() > 200) throw new IllegalArgumentException("Too many transaction items");
        var result = new ArrayList<TransactionItemResponse>(items.size());
        for (var item : items) {
            if (item == null || item.itemName() == null || item.itemName().isBlank()
                    || item.itemName().strip().length() > 180
                    || (item.unit() != null && (item.unit().isBlank() || item.unit().strip().length() > 20))) {
                throw new IllegalArgumentException("Invalid transaction item name or unit");
            }
            var quantity = decimal(item.quantity(), MAX_QUANTITY, 3, true);
            var price = decimal(item.unitPrice(), MAX_PRICE, 2, false);
            var total = decimal(item.lineTotal(), MAX_PRICE, 2, false);
            var discount = decimal(item.discountAmount(), MAX_PRICE, 2, false);
            if (quantity != null && price != null) {
                var gross = quantity.multiply(price).setScale(2, RoundingMode.HALF_UP);
                var net = gross.subtract(discount == null ? BigDecimal.ZERO : discount);
                total = decimal(net, MAX_PRICE, 2, false);
            }
            result.add(new TransactionItemResponse(result.size(), item.itemName().strip(),
                    item.unit() == null ? null : item.unit().strip(), quantity, price, total, discount));
        }
        return List.copyOf(result);
    }

    public static BigDecimal calculatedTotal(List<TransactionItemResponse> items) {
        if (items.isEmpty()) return null;
        BigDecimal amount = BigDecimal.ZERO;
        for (var item : items) {
            if (item.lineTotal() == null) return null;
            amount = amount.add(item.lineTotal());
        }
        return amount;
    }

    public static ReceiptBreakdown normalize(ReceiptBreakdown breakdown) {
        if (breakdown == null) return null;
        if (breakdown.vatMode() == null) throw new IllegalArgumentException("Receipt VAT mode is required");
        return new ReceiptBreakdown(decimal(breakdown.subtotalAmount(), MAX_PRICE, 2, false),
                decimal(breakdown.discountAmount(), MAX_PRICE, 2, false),
                decimal(breakdown.taxAmount(), MAX_PRICE, 2, false), breakdown.vatMode());
    }

    public static BigDecimal reconcile(List<TransactionItemResponse> items, ReceiptBreakdown breakdown) {
        var itemsTotal = calculatedTotal(items);
        if (itemsTotal == null || breakdown == null) return itemsTotal;
        if (breakdown.discountAmount() != null) {
            itemsTotal = itemsTotal.subtract(breakdown.discountAmount());
        }
        if (breakdown.taxAmount() != null && breakdown.taxAmount().signum() > 0) {
            if (breakdown.vatMode() == ReceiptBreakdown.VatMode.UNKNOWN) return null;
            if (breakdown.vatMode() == ReceiptBreakdown.VatMode.EXCLUSIVE) {
                itemsTotal = itemsTotal.add(breakdown.taxAmount());
            }
        }
        return itemsTotal;
    }

    private static BigDecimal decimal(BigDecimal amount, BigDecimal max, int scale, boolean positive) {
        if (amount == null) return null;
        if (amount.signum() < 0 || (positive && amount.signum() == 0) || amount.compareTo(max) > 0
                || amount.stripTrailingZeros().scale() > scale) {
            throw new IllegalArgumentException("Invalid transaction item decimal");
        }
        return amount.setScale(scale, RoundingMode.UNNECESSARY);
    }
}
