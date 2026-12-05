package com.altbank.transaction;

import com.altbank.config.AltBankProperties;
import com.altbank.domain.ErrorCode;
import com.altbank.domain.Money;
import com.altbank.domain.TransactionCommand;
import com.altbank.domain.TransactionType;
import com.altbank.exception.InvalidTransactionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Set;

/** Static validation gate: depends only on the request, never on database state. */
@Component
public class TransactionValidator {

    private static final Set<String> SUPPORTED_CURRENCIES = Set.of(Money.DEFAULT_CURRENCY);

    private final BigDecimal maxAmount;

    @Autowired
    public TransactionValidator(AltBankProperties props) {
        this(props.money().maxAmount());
    }

    public TransactionValidator(BigDecimal maxAmount) {
        this.maxAmount = maxAmount;
    }

    /** @return the validated amount (scale 2). @throws InvalidTransactionException when the request is invalid. */
    public BigDecimal validate(TransactionCommand cmd) {
        BigDecimal amount = Money.requireValid(cmd.amount(), maxAmount);
        if (cmd.currency() == null || !SUPPORTED_CURRENCIES.contains(cmd.currency())) {
            throw new InvalidTransactionException(ErrorCode.CURRENCY_MISMATCH, "Unsupported currency.");
        }
        TransactionType type = cmd.type();
        switch (type) {
            case DEPOSIT -> require(cmd.destinationAccount() != null && cmd.sourceAccount() == null,
                    "A deposit requires only a destination account.");
            case WITHDRAWAL -> require(cmd.sourceAccount() != null && cmd.destinationAccount() == null,
                    "A withdrawal requires only a source account.");
            case TRANSFER -> {
                require(cmd.sourceAccount() != null && cmd.destinationAccount() != null,
                        "A transfer requires a source and a destination account.");
                require(!cmd.sourceAccount().equals(cmd.destinationAccount()),
                        "Source and destination accounts must be different.");
            }
        }
        return amount;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new InvalidTransactionException(message);
        }
    }
}
