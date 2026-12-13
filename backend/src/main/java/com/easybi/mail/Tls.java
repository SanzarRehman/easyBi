package com.easybi.mail;

/** How the SMTP connection is secured: not at all, upgraded with STARTTLS, or TLS from the start (SSL, port 465). */
public enum Tls { NONE, STARTTLS, SSL }
