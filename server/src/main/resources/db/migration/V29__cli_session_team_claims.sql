-- Teams from the CLI (roadmap F1). A CLI session has no claims of its own, so it keeps the team values of the browser
-- session that approved it, and reads those teams' shared credentials while the rule and the teams still match them.
alter table cli_login add column team_claims jsonb not null default '[]';
alter table cli_session add column team_claims jsonb not null default '[]';
