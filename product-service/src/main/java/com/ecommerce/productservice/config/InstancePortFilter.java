package com.ecommerce.productservice.config;

import java.io.IOException;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class InstancePortFilter extends OncePerRequestFilter {

    private final Environment environment;

    public InstancePortFilter(Environment environment) {
        this.environment = environment;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String port = environment.getProperty("local.server.port", 
                      environment.getProperty("server.port", "8081"));
        response.setHeader("X-Instance-Port", port);

        filterChain.doFilter(request, response);
    }
}
