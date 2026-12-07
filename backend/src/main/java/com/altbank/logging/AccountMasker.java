package com.altbank.logging;

/** Masks account numbers for logs: ALT1000001234 -> ALT******1234. */
public final class AccountMasker {

    private AccountMasker() {}

    public static String mask(String accountNumber) {
        if (accountNumber == null) {
            return null;
        }
        int len = accountNumber.length();
        if (len <= 7) {
            return "*".repeat(len);
        }
        return accountNumber.substring(0, 3) + "*".repeat(len - 7) + accountNumber.substring(len - 4);
    }
}
