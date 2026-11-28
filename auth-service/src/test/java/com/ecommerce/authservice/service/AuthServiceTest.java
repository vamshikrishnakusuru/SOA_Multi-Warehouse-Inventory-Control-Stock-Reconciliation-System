package com.ecommerce.authservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ecommerce.authservice.dto.LoginRequest;
import com.ecommerce.authservice.dto.LoginResponse;
import com.ecommerce.authservice.entity.User;
import com.ecommerce.authservice.repository.UserRepository;
import com.ecommerce.authservice.security.JwtService;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, passwordEncoder, jwtService);
    }

    @Test
    void testRegisterUser_Success() {
        User user = new User("alice", "alice@example.com", "plainPassword", "USER");

        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(passwordEncoder.encode("plainPassword")).thenReturn("hashedPassword");

        User savedUser = new User("alice", "alice@example.com", "hashedPassword", "USER");
        savedUser.setUserId(1L);
        when(userRepository.save(any(User.class))).thenReturn(savedUser);

        User result = authService.registerUser(user);

        assertNotNull(result);
        assertEquals(1L, result.getUserId());
        assertEquals("alice", result.getUsername());
        verify(passwordEncoder).encode("plainPassword");
        verify(userRepository).save(user);
    }

    @Test
    void testRegisterUser_DuplicateEmail() {
        User user = new User("bob", "bob@example.com", "password", "USER");
        when(userRepository.existsByEmail("bob@example.com")).thenReturn(true);

        RuntimeException ex = assertThrows(RuntimeException.class, () -> authService.registerUser(user));
        assertTrue(ex.getMessage().contains("already registered"));
    }

    @Test
    void testLogin_Success() {
        LoginRequest request = new LoginRequest("alice@example.com", "password123");
        User user = new User("alice", "alice@example.com", "hashedPassword", "USER");
        user.setUserId(1L);

        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
        when(jwtService.generateToken(1L, "alice", "USER")).thenReturn("sample.jwt.token");

        LoginResponse response = authService.login(request);

        assertNotNull(response);
        assertEquals("sample.jwt.token", response.getToken());
        assertEquals("alice", response.getUsername());
        assertEquals("USER", response.getRole());
        assertEquals(1L, response.getUserId());
    }

    @Test
    void testLogin_InvalidPassword() {
        LoginRequest request = new LoginRequest("alice@example.com", "wrongPassword");
        User user = new User("alice", "alice@example.com", "hashedPassword", "USER");

        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrongPassword", "hashedPassword")).thenReturn(false);

        RuntimeException ex = assertThrows(RuntimeException.class, () -> authService.login(request));
        assertTrue(ex.getMessage().contains("Invalid email or password"));
    }
}
