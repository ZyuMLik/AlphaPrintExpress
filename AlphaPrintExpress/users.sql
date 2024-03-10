create table AlphaPrintExpress.users
(
    id       int auto_increment
        primary key,
    name     varchar(50)  null,
    password varchar(100) null,
    roles    varchar(100) null,
    constraint users_pk
        unique (name)
);

