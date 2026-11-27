package dev.restjack.evotweaks.client.travel;

import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.common.JourneyMapPlugin;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/** JourneyMap finds this class by its annotation and hands over its API. Never referenced when JourneyMap is absent. */
@JourneyMapPlugin(apiVersion = "2.0.0")
public final class JourneyMapHook implements IClientPlugin {
    static volatile IClientAPI api;

    @Override
    public void initialize(IClientAPI clientApi) {
        api = clientApi;
    }

    @Override
    public String getModId() {
        return MODID;
    }
}
