package io.github.seel110.client;

import io.github.seel110.party.PartyPayloads;

import java.util.List;
import java.util.Optional;

/** サーバーから届いたパーティの様子（クライアントだけ） */
public final class PartyClient {

    private static PartyPayloads.State state;

    private PartyClient() {
    }

    public static void receive(PartyPayloads.State payload) {
        state = payload;
    }

    public static Optional<PartyPayloads.State> state() {
        return Optional.ofNullable(state);
    }

    public static List<PartyPayloads.Member> members() {
        return state == null ? List.of() : state.members();
    }

    public static boolean inParty() {
        return state != null && state.members().size() >= 2;
    }
}
