create table AlphaPrintExpress.papers
(
    id              int auto_increment
        primary key,
    cell            varchar(10)  null,
    name            varchar(200) null,
    density         int          not null,
    width           int          not null,
    height          int          not null,
    sheets          int          not null,
    date_of_changes date         null
);

