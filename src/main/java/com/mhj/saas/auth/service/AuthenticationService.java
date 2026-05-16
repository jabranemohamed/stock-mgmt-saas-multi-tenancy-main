package com.mhj.saas.auth.service;

import com.mhj.saas.auth.requests.LoginRequest;
import com.mhj.saas.auth.responses.LoginResponse;

public interface AuthenticationService {

    LoginResponse login(final LoginRequest request);
}
