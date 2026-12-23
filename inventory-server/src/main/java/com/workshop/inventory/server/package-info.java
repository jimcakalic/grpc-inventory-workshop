/**
 * Entry point and Spring Boot configuration for the {@code inventory-server} shard node.
 *
 * <p>Each instance owns a single logical shard identifier and registers itself with the
 * {@code registry} service over a persistent gRPC heartbeat stream.
 */
package com.workshop.inventory.server;
