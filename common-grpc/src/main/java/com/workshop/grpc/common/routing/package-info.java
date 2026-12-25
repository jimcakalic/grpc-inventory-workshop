/**
 * Workshop gRPC client-side load balancing based on registry instance identity and inventory SKU shard affinity.
 *
 * <p>Balancers own their subchannels and shut them down when endpoints leave the resolved
 * topology or the parent channel terminates.</p>
 */
package com.workshop.grpc.common.routing;