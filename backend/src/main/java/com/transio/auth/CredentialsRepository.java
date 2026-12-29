package com.transio.auth;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface CredentialsRepository extends JpaRepository<PasswordCredential, UUID> {}
