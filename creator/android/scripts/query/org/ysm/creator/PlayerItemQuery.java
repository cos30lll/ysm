package org.ysm.creator;

import dev.semaweave.program.ProgramNode;

enum PlayerItemQuery {
    MAIN(1, "mainhand_charged_crossbow"),
    OFF(2, "offhand_charged_crossbow"),
    FISHING(4, "is_fishing");

    final int mask;
    final String symbol, field;

    PlayerItemQuery(int mask, String name) {
        this.mask = mask;
        symbol = "ysm:" + name;
        field = "variable.ysm_" + name;
    }

    static PlayerItemQuery named(String name) {
        for (PlayerItemQuery query : values())
            if (query.symbol.equals(name))
                return query;
        return null;
    }

    static String bedrockScalar(ProgramNode node) {
        if (node instanceof ProgramNode.Symbol s && s.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && s.arguments().isEmpty()
                && (s.accessForm() == ProgramNode.AccessForm.READ
                        || s.accessForm() == ProgramNode.AccessForm.INVOKE)) {
            PlayerItemQuery query = named(s.ref().name());
            if (query != null)
                return query.field;
        }
        return null;
    }
}
