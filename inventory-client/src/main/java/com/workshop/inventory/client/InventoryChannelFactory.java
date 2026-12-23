package com.workshop.inventory.client;

import io.grpc.ManagedChannel;

/**
 * Creates the explicitly configured inventory channel after discovery providers are registered.
 */
public interface InventoryChannelFactory {

    /**
     * Builds a plaintext channel targeting the registry-backed inventory resolver.
     *
     * @param target gRPC target URI
     * @return managed inventory channel
     */
    ManagedChannel open(String target);
}