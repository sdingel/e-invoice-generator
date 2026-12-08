package de.steffendingel.einvoicegenerator.zugferd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import de.steffendingel.einvoicegenerator.api.TestData;

import org.junit.jupiter.api.Test;

/** The bank details of the configured seller for the template. */
class BankAccountTest {

    @Test
    void takesIbanAndBicOfTheSeller() {
        assertThat(BankAccount.of(TestData.seller()))
                .isEqualTo(new BankAccount("DE89370400440532013000", "COBADEFFXXX"));
    }

    @Test
    void requiresASellerWithIban() {
        assertThatIllegalArgumentException().isThrownBy(() -> BankAccount.of(TestData.seller().withoutBankDetails()))
                .withMessage("seller.iban is missing");
    }

    @Test
    void isNormalizedAndCheckedLikeTheBankDetailsOfASeller() {
        assertThat(new BankAccount("DE89 3704 0044 0532 0130 00", "COBA DEFF XXX"))
                .isEqualTo(new BankAccount("DE89370400440532013000", "COBADEFFXXX"));
        assertThat(new BankAccount("DE89370400440532013000", " ").bic()).isNull();
        assertThatNullPointerException().isThrownBy(() -> new BankAccount(null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new BankAccount("DE88370400440532013000", null))
                .withMessageContaining("iban has wrong check digits");
        assertThatIllegalArgumentException().isThrownBy(() -> new BankAccount("DE89370400440532013000", "COBA"))
                .withMessageContaining("bic must consist of 8 or 11");
    }

    @Test
    void isOfASellerWithTheSameIbanAndBic() {
        BankAccount account = BankAccount.of(TestData.seller());

        assertThat(account.isOf(TestData.seller())).isTrue();
        assertThat(account.isOf(TestData.seller().withoutBankDetails())).isFalse();
        assertThat(new BankAccount("DE89370400440532013000", null).isOf(TestData.seller())).isFalse();
    }
}
