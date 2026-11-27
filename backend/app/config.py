import logging
import secrets
from typing import List
from pydantic import model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

_logger = logging.getLogger(__name__)

_INSECURE_JWT_DEFAULTS = {
    "",
    "default_secret_key_smart_cattle",
    "your_super_secret_jwt_key_here",
    "secret",
    "changeme",
}

_INSECURE_ADMIN_PASSWORDS = {
    "",
    "admin",
    "password",
    "123456",
    "your_secure_password_here",
}


class Settings(BaseSettings):
    ENVIRONMENT: str = "development"
    DATABASE_URL: str = "sqlite:///./smart_cattle.db"
    REDIS_URL: str = "redis://localhost:6379"
    SERIAL_PORT: str = "AUTO"
    SERIAL_BAUDRATE: int = 9600
    PAUSE_SERIAL: bool = False
    JWT_SECRET: str = ""
    
    # SMS Alert Configuration
    ALERT_PHONE_NUMBER: str = "+91XXXXXXXXXX"
    SMS_ALERT_ENABLED: bool = True
    SMS_PHONE_NUMBER: str = "+91XXXXXXXXXX"
    SMS_PROVIDER: str = "fast2sms"  # Options: "fast2sms", "twilio", "msg91", "mock"
    
    # SMS Gateway Credentials (leave empty in git; set in .env)
    FAST2SMS_API_KEY: str = ""
    TWILIO_ACCOUNT_SID: str = ""
    TWILIO_AUTH_TOKEN: str = ""
    TWILIO_FROM_NUMBER: str = ""
    MSG91_AUTH_KEY: str = ""
    MSG91_SENDER_ID: str = "SMTCAT"
    
    CORS_ORIGINS: str = "*"
    API_HOST: str = "0.0.0.0"
    API_PORT: int = 8000
    JWT_ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 30
    ADMIN_USERNAME: str = "admin"
    ADMIN_PASSWORD: str = ""
    
    HARDWARE_MODE: str = "real"
    ALLOW_SIMULATION: bool = False
    TIMEZONE: str = "Asia/Kolkata"
    
    @model_validator(mode="after")
    def validate_security_configuration(self) -> "Settings":
        env = (self.ENVIRONMENT or "development").strip().lower()
        jwt_secret = (self.JWT_SECRET or "").strip()
        admin_pw = (self.ADMIN_PASSWORD or "").strip()
        cors = (self.CORS_ORIGINS or "").strip()

        if env == "production":
            if jwt_secret in _INSECURE_JWT_DEFAULTS or len(jwt_secret) < 32:
                raise ValueError(
                    "SECURITY ERROR: JWT_SECRET must be set to a cryptographically strong "
                    "secret (>= 32 chars) in production."
                )
            if admin_pw in _INSECURE_ADMIN_PASSWORDS or len(admin_pw) < 8:
                raise ValueError(
                    "SECURITY ERROR: ADMIN_PASSWORD must be changed from placeholder/default "
                    "and be >= 8 characters in production."
                )
            if cors == "*":
                raise ValueError(
                    "SECURITY ERROR: CORS_ORIGINS cannot be wildcard '*' in production."
                )
        else:
            if jwt_secret in _INSECURE_JWT_DEFAULTS or len(jwt_secret) < 16:
                self.JWT_SECRET = secrets.token_urlsafe(32)
                _logger.warning(
                    "[SECURITY] Weak/placeholder JWT_SECRET in %s mode; generated ephemeral session key.",
                    env,
                )
            if admin_pw in _INSECURE_ADMIN_PASSWORDS:
                self.ADMIN_PASSWORD = secrets.token_urlsafe(16)
                _logger.warning(
                    "[SECURITY] Weak/placeholder ADMIN_PASSWORD in %s mode; generated ephemeral password.",
                    env,
                )
        return self

    @property
    def cors_origins_list(self) -> List[str]:
        return [origin.strip() for origin in self.CORS_ORIGINS.split(",")]

    @property
    def target_phone_number(self) -> str:
        if self.ALERT_PHONE_NUMBER and "X" not in self.ALERT_PHONE_NUMBER:
            return self.ALERT_PHONE_NUMBER
        if self.SMS_PHONE_NUMBER and "X" not in self.SMS_PHONE_NUMBER:
            return self.SMS_PHONE_NUMBER
        return self.ALERT_PHONE_NUMBER

    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

settings = Settings()
