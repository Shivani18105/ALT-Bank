package com.altbank.unit;

import com.altbank.domain.Channel;
import com.altbank.domain.Money;
import com.altbank.domain.TransactionCommand;
import com.altbank.exception.InvalidTransactionException;
import com.altbank.transaction.TransactionValidator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class MoneyAndValidatorTest {

    private static final BigDecimal MAX = new BigDecimal("10000000.00");
    private final TransactionValidator validator = new TransactionValidator(MAX);

    private static TransactionCommand deposit(BigDecimal amount) {
        return TransactionCommand.deposit("TXN000001", "ALT1000000001", amount, Channel.ATM, "c", "u");
    }

    @Test
    void acceptsTwoDecimalAmountsAndNormalisesScale() {
        assertEquals(new BigDecimal("12500.00"), Money.requireValid(new BigDecimal("12500"), MAX));
        assertEquals(new BigDecimal("0.01"), Money.requireValid(new BigDecimal("0.010"), MAX));
    }

    @Test
    void rejectsNullZeroNegativeAndTooPrecise() {
        assertThrows(InvalidTransactionException.class, () -> Money.requireValid(null, MAX));
        assertThrows(InvalidTransactionException.class, () -> Money.requireValid(BigDecimal.ZERO, MAX));
        assertThrows(InvalidTransactionException.class, () -> Money.requireValid(new BigDecimal("-5"), MAX));
        assertThrows(InvalidTransactionException.class, () -> Money.requireValid(new BigDecimal("1.001"), MAX));
        assertThrows(InvalidTransactionException.class, () -> Money.requireValid(new BigDecimal("10000000.01"), MAX));
    }

    @Test
    void neverRoundsSilently() {
        InvalidTransactionException e = assertThrows(InvalidTransactionException.class,
                () -> Money.requireValid(new BigDecimal("10.005"), MAX));
        assertTrue(e.getMessage().contains("decimal places"));
    }

    @Test
    void storableHandlesAbsurdAmounts() {
        assertNull(Money.storable(null));
        assertNull(Money.storable(new BigDecimal("1E+30")));
        assertNull(Money.storable(new BigDecimal("0.00001")));
        assertEquals(0, new BigDecimal("-5.25").compareTo(Money.storable(new BigDecimal("-5.25"))));
    }

    @Test
    void transferToSameAccountIsRejected() {
        TransactionCommand same = TransactionCommand.transfer("TXN000002", "ALT1000000001", "ALT1000000001",
                new BigDecimal("1.00"), Channel.ATM, "c", "u");
        assertThrows(InvalidTransactionException.class, () -> validator.validate(same));
    }

    @Test
    void validDepositPasses() {
        assertEquals(new BigDecimal("5.00"), validator.validate(deposit(new BigDecimal("5"))));
    }

    @Test
    void unsupportedCurrencyIsRejected() {
        TransactionCommand usd = new TransactionCommand("TXN000003", com.altbank.domain.TransactionType.DEPOSIT, null,
                "ALT1000000001", new BigDecimal("1.00"), "USD", Channel.ATM, "c", "u");
        assertThrows(InvalidTransactionException.class, () -> validator.validate(usd));
    }
}
