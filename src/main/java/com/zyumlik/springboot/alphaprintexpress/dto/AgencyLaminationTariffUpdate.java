package com.zyumlik.springboot.alphaprintexpress.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;

@JsonDeserialize(using = AgencyLaminationTariffUpdate.Deserializer.class)
public record AgencyLaminationTariffUpdate(Prices original, Prices updated) {
    public record Prices(int from1, int from10, int from25, int from50, int from100, int from250, int from500) {
    }

    public static final class Deserializer extends JsonDeserializer<AgencyLaminationTariffUpdate> {
        @Override
        public AgencyLaminationTariffUpdate deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            JsonNode body = ((ObjectMapper) parser.getCodec()).reader()
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(parser);
            if (!body.isObject() || body.size() != 2 || !body.has("original") || !body.has("updated")) {
                return context.reportInputMismatch(AgencyLaminationTariffUpdate.class,
                        "Expected exactly original and updated tariff sets");
            }
            return new AgencyLaminationTariffUpdate(
                    prices(body.get("original"), Integer.MIN_VALUE, context),
                    prices(body.get("updated"), 1, context));
        }

        private static Prices prices(JsonNode node, int minimum, DeserializationContext context) throws IOException {
            if (!node.isObject() || node.size() != 7) {
                return context.reportInputMismatch(Prices.class, "Expected exactly seven tariff fields");
            }
            return new Prices(
                    price(node, "from1", minimum, context), price(node, "from10", minimum, context),
                    price(node, "from25", minimum, context), price(node, "from50", minimum, context),
                    price(node, "from100", minimum, context), price(node, "from250", minimum, context),
                    price(node, "from500", minimum, context));
        }

        private static int price(JsonNode node, String field, int minimum, DeserializationContext context)
                throws IOException {
            JsonNode value = node.path(field);
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < minimum) {
                return context.reportInputMismatch(Prices.class, "Invalid integer tariff for %s", field);
            }
            return value.intValue();
        }
    }
}
