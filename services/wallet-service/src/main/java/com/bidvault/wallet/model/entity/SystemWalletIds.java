package com.bidvault.wallet.model.entity;

import java.util.UUID;

public final class SystemWalletIds {

    private SystemWalletIds() {
    }

    public static final UUID EXTERNAL_FUNDING = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID PLATFORM_ESCROW = UUID.fromString("00000000-0000-0000-0000-000000000002");
    public static final UUID PLATFORM_FEE = UUID.fromString("00000000-0000-0000-0000-000000000003");
}
