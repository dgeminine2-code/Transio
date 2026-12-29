package com.transio.auth;

import com.transio.user.AccountDirectory;
import jakarta.validation.Validator;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

@Component
class OwnerInitialization implements SmartInitializingSingleton {
    private final AuthProperties properties;
    private final AuthenticationService auth;
    private final Validator validator;

    OwnerInitialization(AuthProperties properties, AuthenticationService auth, Validator validator) {
        this.properties = properties;
        this.auth = auth;
        this.validator = validator;
    }

    @Override
    public void afterSingletonsInstantiated() {
        String email = properties.ownerEmail();
        String password = properties.ownerPassword();
        if (email.isEmpty() && password.isEmpty()) {
            return;
        }
        if (!validator.validateValue(AuthController.Registration.class, "email", email).isEmpty()
                || !PasswordPolicy.suitableForRegistration(password)) {
            throw new IllegalStateException("Owner initialization requires a valid email and password");
        }
        try {
            auth.initializeOwner(email, password);
        } catch (AccountDirectory.AccountConflict ex) {
            throw new IllegalStateException("Owner initialization conflicts with an existing account");
        }
    }
}
