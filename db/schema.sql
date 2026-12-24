BEGIN;

CREATE TABLE users (
    id serial PRIMARY KEY,
    username text UNIQUE NOT NULL,
    password text NOT NULL,
    email text UNIQUE NOT NULL,
    role text NOT NULL DEFAULT 'USER',
    profile_image text,
    is_online boolean DEFAULT false,
    is_blocked boolean DEFAULT false,
    last_seen timestamp DEFAULT now(),
    blocked_until timestamp,
    login_failures smallint NOT NULL DEFAULT 0,
    last_login_failure timestamptz,
    created_at timestamp DEFAULT now(),
    display_name varchar(60) NOT NULL DEFAULT '',
    bio varchar(280) NOT NULL DEFAULT '',
    region varchar(80) NOT NULL DEFAULT '',
    premium_demo boolean NOT NULL DEFAULT false,
    accent text NOT NULL DEFAULT 'indigo',
    session_version bigint NOT NULL DEFAULT 0
);

CREATE TABLE chats (
    id serial PRIMARY KEY,
    name text,
    is_group boolean DEFAULT false,
    created_by integer REFERENCES users,
    created_at timestamp DEFAULT now()
);

CREATE TABLE chat_participants (
    chat_id integer REFERENCES chats,
    user_id integer REFERENCES users,
    cleared_through integer NOT NULL DEFAULT 0,
    last_read_id integer NOT NULL DEFAULT 0,
    pinned boolean NOT NULL DEFAULT false,
    PRIMARY KEY (chat_id, user_id)
);
CREATE INDEX participants_by_user ON chat_participants (user_id, chat_id);

CREATE TABLE contacts (
    user_id integer REFERENCES users,
    contact_id integer REFERENCES users,
    PRIMARY KEY (user_id, contact_id)
);

CREATE TABLE friend_requests (
    id serial PRIMARY KEY,
    from_user_id integer REFERENCES users,
    to_user_id integer REFERENCES users,
    status text DEFAULT 'PENDING',
    created_at timestamp DEFAULT now()
);

CREATE TABLE messages (
    id serial PRIMARY KEY,
    chat_id integer NOT NULL REFERENCES chats,
    sender_id integer NOT NULL REFERENCES users,
    content text,
    is_deleted boolean DEFAULT false,
    has_file boolean DEFAULT false,
    file_name text,
    file_type text,
    file_url text,
    file_size bigint,
    created_at timestamp DEFAULT now(),
    reply_to_id integer REFERENCES messages (id) ON DELETE SET NULL,
    edited_at timestamp
);
CREATE INDEX messages_history ON messages (chat_id, created_at);
CREATE INDEX messages_file_url ON messages (file_url) WHERE has_file AND NOT is_deleted;
CREATE INDEX messages_visible_chat_id ON messages (chat_id, id DESC) WHERE NOT is_deleted;

CREATE TABLE message_reactions (
    message_id integer NOT NULL REFERENCES messages (id) ON DELETE CASCADE,
    user_id integer NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    emoji text NOT NULL,
    PRIMARY KEY (message_id, user_id)
);

CREATE TABLE reports (
    id serial PRIMARY KEY,
    message_id integer REFERENCES messages,
    reporter_id integer REFERENCES users,
    reason text,
    status text DEFAULT 'PENDING',
    admin_decision text,
    created_at timestamp DEFAULT now()
);
CREATE INDEX reports_pending ON reports (created_at, id) WHERE status = 'PENDING';

CREATE TABLE admin_logs (
    id serial PRIMARY KEY,
    admin_id integer REFERENCES users,
    target_user_id integer REFERENCES users,
    action text,
    reason text,
    details text,
    created_at timestamp DEFAULT now()
);

COMMIT;
