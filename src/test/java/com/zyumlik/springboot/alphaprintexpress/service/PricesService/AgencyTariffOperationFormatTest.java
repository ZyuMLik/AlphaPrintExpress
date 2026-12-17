package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgencyTariffOperationFormatTest {
    @Test
    void matchesIndependentPythonStructAndHashlibVector() {
        var original = new Prices(Integer.MIN_VALUE, -1, 0, 4, 5, 6, Integer.MAX_VALUE);
        var updated = new Prices(1, Integer.MAX_VALUE, 3, 4, 5, 6, 7);
        var request = new AgencyLaminationTariffUpdate(original, updated);
        var account = UUID.fromString("00000000-0000-4000-8000-000000000007");
        var tariff = UUID.fromString("00000000-0000-4000-8000-000000000011");
        assertThat(AgencyTariffOperationFormat.canonical(7, account, 11, tariff, request)).hasSize(122);
        assertThat(HexFormat.of().formatHex(AgencyTariffOperationFormat.fingerprint(7, account, 11, tariff, request)))
                .isEqualTo("6bcc6e47b6412daba59a3b4e71a13cae6008094385cb8b4b8a71852c1f8f4b92");
        byte[] result = HexFormat.of().parseHex("000000017fffffff0000000300000004000000050000000600000007");
        assertThat(AgencyTariffOperationFormat.prices(updated)).containsExactly(result);
        assertThat(AgencyTariffOperationFormat.prices(result)).isEqualTo(updated);
    }
}
