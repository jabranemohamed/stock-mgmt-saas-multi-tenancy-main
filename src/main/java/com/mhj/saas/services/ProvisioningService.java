package com.mhj.saas.services;

import com.mhj.saas.entities.Tenant;

public interface ProvisioningService {

    void provisionTenant(final Tenant tenant);
}
