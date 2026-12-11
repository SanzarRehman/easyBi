-- Users signed in through Keycloak (or another OIDC provider). Their roles and attribute claims are refreshed from
-- the provider at every sign-in; local passwords are then unused, so the hash becomes optional.

alter table app_user alter column password_hash drop not null;
alter table app_user add column idp_subject varchar(255);
alter table app_user add column idp_claims jsonb;
alter table app_user add column last_login_at timestamptz;
create unique index ux_app_user_idp_subject on app_user (idp_subject) where idp_subject is not null;
