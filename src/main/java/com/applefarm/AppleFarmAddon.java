package com.applefarm;

import com.applefarm.modules.AppleFarmer;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Modules;

public class AppleFarmAddon extends MeteorAddon {
    @Override
    public void onInitialize() {
        Modules.get().add(new AppleFarmer());
    }

    @Override
    public String getPackage() {
        return "com.applefarm";
    }
}
