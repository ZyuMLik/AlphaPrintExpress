package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

final class AgencyTariffOperationFormat {
    private static final byte[] DOMAIN = "APE/AGENCY-TARIFF/WRITE\0".getBytes(StandardCharsets.US_ASCII);
    static final short VERSION = 1;

    private AgencyTariffOperationFormat() {}

    static byte[] canonical(int actor, UUID account, int tariff, UUID instance, AgencyLaminationTariffUpdate body) {
        return ByteBuffer.allocate(122).put(DOMAIN).putShort(VERSION)
                .putInt(actor).put(uuid(account)).putInt(tariff).put(uuid(instance))
                .put(prices(body.original())).put(prices(body.updated())).array();
    }

    static byte[] fingerprint(int actor, UUID account, int tariff, UUID instance, AgencyLaminationTariffUpdate body) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical(actor, account, tariff, instance, body));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static byte[] uuid(UUID value) {
        return ByteBuffer.allocate(16).putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits()).array();
    }

    static UUID uuid(byte[] bytes) {
        if (bytes == null || bytes.length != 16) throw new IllegalStateException("Invalid stored UUID");
        var data = ByteBuffer.wrap(bytes);
        return new UUID(data.getLong(), data.getLong());
    }

    static byte[] prices(Prices prices) {
        return ByteBuffer.allocate(28).putInt(prices.from1()).putInt(prices.from10()).putInt(prices.from25())
                .putInt(prices.from50()).putInt(prices.from100()).putInt(prices.from250()).putInt(prices.from500()).array();
    }

    static Prices prices(byte[] bytes) {
        if (bytes == null || bytes.length != 28) throw new IllegalStateException("Invalid stored tariff result");
        var data = ByteBuffer.wrap(bytes);
        return new Prices(data.getInt(), data.getInt(), data.getInt(), data.getInt(), data.getInt(), data.getInt(), data.getInt());
    }
}
