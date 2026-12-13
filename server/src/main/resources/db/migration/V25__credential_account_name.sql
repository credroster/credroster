-- The account's name at the source (a Forgejo or Gitea login), shown next to source_subject where that is a numeric
-- id. Matching still uses source_subject, because a login can be renamed. Filled at each credential's next check.
alter table credential add column source_account_name varchar(255);
