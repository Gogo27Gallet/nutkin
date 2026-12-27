-- Nutkin : schéma Supabase. À coller dans SQL Editor (projet vierge).
-- Dates en millisecondes (bigint) : même format sur Android, extension web et appli ordinateur.
-- synced_at est posé par le serveur : c'est le curseur de lecture (aucun souci d'horloge entre appareils).

create or replace function nutkin_now_ms() returns bigint language sql stable as
$$ select (extract(epoch from clock_timestamp()) * 1000)::bigint $$;

create table if not exists public.collections (
  user_id    uuid   not null default auth.uid() references auth.users(id) on delete cascade,
  uid        text   not null,
  name       text   not null default '',
  emoji      text   not null default '📁',
  slug       text   not null default '',
  position   int    not null default 0,
  rules      text   not null default '',
  created_at bigint not null default nutkin_now_ms(),
  updated_at bigint not null default nutkin_now_ms(),
  synced_at  bigint not null default nutkin_now_ms(),
  deleted_at bigint,
  primary key (user_id, uid)
);

create table if not exists public.saves (
  user_id        uuid   not null default auth.uid() references auth.users(id) on delete cascade,
  uid            text   not null,
  url            text   not null,
  platform       text   not null default 'Web',
  title          text   not null default '',
  caption        text   not null default '',
  author         text   not null default '',
  thumbnail_url  text,
  note           text   not null default '',
  collection_uid text,
  place_name     text   not null default '',
  place_address  text   not null default '',
  lat            double precision,
  lon            double precision,
  meta_status    text   not null default 'DONE',
  created_at     bigint not null default nutkin_now_ms(),
  updated_at     bigint not null default nutkin_now_ms(),
  synced_at      bigint not null default nutkin_now_ms(),
  deleted_at     bigint,
  primary key (user_id, uid)
);

-- v4 : plusieurs lieux par vidéo (tableau JSON, même forme sur tous les clients), favoris, « fait ».
-- Sans risque sur un projet existant : à relancer tel quel.
alter table public.saves add column if not exists places   jsonb   not null default '[]'::jsonb;
alter table public.saves add column if not exists favorite boolean not null default false;
alter table public.saves add column if not exists done     boolean not null default false;
alter table public.saves add column if not exists music      text not null default '';
alter table public.saves add column if not exists transcript text not null default '';
alter table public.saves add column if not exists also       text not null default '';
-- Chaque élément de places : { uid, name, address, lat, lon, category, emoji, kind, context, osm_id, website, phone,
--   opening_hours, cuisine, photo_url, note, position, confidence, source, enrich_status, created_at, updated_at }.
-- Le premier (position 0) est aussi recopié dans place_name / place_address / lat / lon pour les clients anciens.

create index if not exists saves_sync_idx       on public.saves (user_id, synced_at);
create index if not exists collections_sync_idx on public.collections (user_id, synced_at);
create index if not exists saves_url_idx        on public.saves (user_id, url);

-- synced_at : toujours l'heure du serveur, croissante (même si un client en envoie une).
create or replace function nutkin_touch_synced() returns trigger language plpgsql as $$
begin
  new.synced_at := greatest(nutkin_now_ms(), coalesce(old.synced_at, 0) + 1);
  return new;
end $$;

drop trigger if exists saves_touch on public.saves;
create trigger saves_touch before insert or update on public.saves
  for each row execute function nutkin_touch_synced();
drop trigger if exists collections_touch on public.collections;
create trigger collections_touch before insert or update on public.collections
  for each row execute function nutkin_touch_synced();

-- Chaque personne ne voit et n'écrit que ses lignes.
alter table public.saves       enable row level security;
alter table public.collections enable row level security;

drop policy if exists "saves: les siennes" on public.saves;
create policy "saves: les siennes" on public.saves
  for all using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists "collections: les siennes" on public.collections;
create policy "collections: les siennes" on public.collections
  for all using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Suppression du compte : tout part avec l'utilisateur (on delete cascade).

-- ---------- Partage d'une playlist (lien public, lecture seule) ----------
-- Un instantané : les destinataires n'ont pas besoin de compte. Lecture via la fonction ci-dessous, jamais directe.
create table if not exists public.playlist_shares (
  token      text primary key,
  user_id    uuid   not null default auth.uid() references auth.users(id) on delete cascade,
  title      text   not null default '',
  emoji      text   not null default '📁',
  items      jsonb  not null default '[]'::jsonb,
  created_at bigint not null default nutkin_now_ms()
);
alter table public.playlist_shares enable row level security;
drop policy if exists "shares: les siens" on public.playlist_shares;
create policy "shares: les siens" on public.playlist_shares
  for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create or replace function public.get_playlist_share(p_token text) returns jsonb
language sql security definer set search_path = public as $$
  select jsonb_build_object('title', title, 'emoji', emoji, 'items', items, 'created_at', created_at)
  from public.playlist_shares where token = p_token
$$;
grant execute on function public.get_playlist_share(text) to anon, authenticated;

-- ---------- Tri assisté par IA : quota quotidien par personne ----------
create table if not exists public.ai_usage (
  user_id uuid not null references auth.users(id) on delete cascade,
  day     date not null,
  count   int  not null default 0,
  primary key (user_id, day)
);
alter table public.ai_usage enable row level security;  -- aucune policy : seule la fonction serveur (service role) y accède

create or replace function public.nutkin_ai_hit(p_user uuid, p_day date) returns int
language sql security definer set search_path = public as $$
  insert into public.ai_usage (user_id, day, count) values (p_user, p_day, 1)
  on conflict (user_id, day) do update set count = public.ai_usage.count + 1
  returning count
$$;
revoke all on function public.nutkin_ai_hit(uuid, date) from public, anon, authenticated;

-- v5 : ajout automatique et conditions des playlists (base créée avant)
alter table public.collections add column if not exists rules text not null default '';

-- ---------- v6 : droits explicites (les projets récents n'exposent plus les tables d'office) ----------
grant usage on schema public to anon, authenticated;
grant select, insert, update, delete on public.saves, public.collections, public.playlist_shares to authenticated;

-- ---------- v6 : suppression du compte depuis les apps et l'extension ----------
-- La personne ne peut supprimer que son propre compte ; tout le reste part avec (on delete cascade).
create or replace function public.delete_account() returns void
language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'not signed in'; end if;
  delete from auth.users where id = auth.uid();
end $$;
revoke all on function public.delete_account() from public, anon;
grant execute on function public.delete_account() to authenticated;
