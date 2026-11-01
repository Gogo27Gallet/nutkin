-- Liste d'attente : à coller dans le SQL Editor de Supabase (projet dédié au site).
-- Règle : n'importe qui peut AJOUTER une adresse (anon, INSERT seul), personne ne peut la LIRE depuis le navigateur.
create table if not exists public.waitlist (
  id         bigint generated always as identity primary key,
  email      text not null check (char_length(email) between 3 and 254 and email like '%@%'),
  -- facultatif, format international (+33612345678)
  phone      text check (phone is null or phone ~ '^\+[0-9]{8,15}$'),
  -- facultatif : le téléphone de la personne (android, ios, both)
  platform   text check (platform is null or platform in ('android', 'ios', 'both')),
  source     text not null default 'site' check (char_length(source) <= 60),
  created_at timestamptz not null default now(),
  constraint waitlist_email_key unique (email)
);

alter table public.waitlist enable row level security;

drop policy if exists "waitlist: inscription publique" on public.waitlist;
create policy "waitlist: inscription publique" on public.waitlist
  for insert to anon, authenticated with check (true);
-- Aucune policy SELECT : la liste ne se lit qu'avec le tableau de bord Supabase (rôle propriétaire).

-- Table déjà créée avant l'ajout du numéro :
alter table public.waitlist add column if not exists phone text check (phone is null or phone ~ '^\+[0-9]{8,15}$');

-- Table déjà créée avant l'ajout de la plateforme (Android / iPhone) :
alter table public.waitlist add column if not exists platform text check (platform is null or platform in ('android', 'ios', 'both'));
