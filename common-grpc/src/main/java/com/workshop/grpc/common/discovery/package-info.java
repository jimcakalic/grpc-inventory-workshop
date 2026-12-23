/**
 * Registry-backed gRPC name resolution and endpoint metadata shared by workshop clients.
 *
 * <p>Resolvers own no transport channels; their callers manage shared channel and scheduler
 * lifecycles explicitly.</p>
 */
package com.workshop.grpc.common.discovery;