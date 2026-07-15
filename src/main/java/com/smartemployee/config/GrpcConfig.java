package com.smartemployee.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * gRPC server configuration.
 * The actual gRPC server is configured via application.yml (grpc.server.port).
 * This class provides additional programmatic configuration if needed.
 */
@Configuration
public class GrpcConfig {

    @Value("${grpc.server.port:9090}")
    private int grpcPort;

    public int getGrpcPort() {
        return grpcPort;
    }
}
