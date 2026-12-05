-- ============================================================================
-- Lexiaa Time: dukungan TikTok (api streak, leaderboard, restore terpisah dari ML)
--
-- CARA PAKAI:
--   1. Buka Supabase -> SQL Editor -> New query -> tempel SEMUA isi file ini -> Run.
--   2. BARU setelah itu install APK versi baru.
--   3. Aman dijalankan ulang (idempotent). APK lama tetap jalan karena semua
--      parameter baru punya default 'ml'.
--
-- Target harian: ML 30 menit (1.800.000 ms), TikTok 60 menit (3.600.000 ms).
-- Data lama otomatis jadi app = 'ml'.
-- ============================================================================

begin;

-- ---------------------------------------------------------------------------
-- 1. Kolom `app` di dua tabel
-- ---------------------------------------------------------------------------
alter table public.daily_play      add column if not exists app text not null default 'ml';
alter table public.streak_restores add column if not exists app text not null default 'ml';

alter table public.daily_play      drop constraint if exists daily_play_app_chk;
alter table public.streak_restores drop constraint if exists streak_restores_app_chk;
alter table public.daily_play      add constraint daily_play_app_chk      check (app in ('ml', 'tiktok'));
alter table public.streak_restores add constraint streak_restores_app_chk check (app in ('ml', 'tiktok'));

-- ---------------------------------------------------------------------------
-- 2. Primary key / unique lama (user_id, day) diganti (user_id, day, app)
--    Semua unique constraint/index lama di dua tabel ini dibuang dulu, lalu
--    dipasang PK baru. Cek hasil akhirnya di bagian VERIFIKASI paling bawah.
-- ---------------------------------------------------------------------------
do $$
declare r record;
begin
  for r in
    select c.relname as tbl, i.indexrelid::regclass::text as idx, con.conname
    from pg_index i
    join pg_class c     on c.oid = i.indrelid
    join pg_namespace n on n.oid = c.relnamespace and n.nspname = 'public'
    left join pg_constraint con on con.conindid = i.indexrelid and con.contype in ('p', 'u')
    where c.relname in ('daily_play', 'streak_restores') and i.indisunique
  loop
    if r.conname is not null then
      execute format('alter table public.%I drop constraint %I', r.tbl, r.conname);
    else
      execute format('drop index %s', r.idx);
    end if;
  end loop;
end $$;

alter table public.daily_play      add primary key (user_id, day, app);
alter table public.streak_restores add primary key (user_id, day, app);

-- ---------------------------------------------------------------------------
-- 3. Fungsi lama (tanpa p_app) dibuang supaya tidak bentrok dengan versi baru
-- ---------------------------------------------------------------------------
drop function if exists public.day_ok(uuid, date);
drop function if exists public.calc_streak(uuid);
drop function if exists public.upload_day(date, bigint);
drop function if exists public.restore_streak();
drop function if exists public.my_stats();
drop function if exists public.leaderboard(integer);

-- ---------------------------------------------------------------------------
-- 4. Fungsi baru
-- ---------------------------------------------------------------------------

-- target harian per aplikasi (ms)
create or replace function public.goal_ms(p_app text)
returns bigint
language sql
immutable
as $$ select case p_app when 'tiktok' then 3600000::bigint else 1800000::bigint end $$;

create or replace function public.day_ok(p_uid uuid, p_day date, p_app text default 'ml')
returns boolean
language sql
stable security definer
set search_path to 'public'
as $$
  select exists (select 1 from public.daily_play
                  where user_id = p_uid and day = p_day and app = p_app
                    and millis >= public.goal_ms(p_app))
      or exists (select 1 from public.streak_restores
                  where user_id = p_uid and day = p_day and app = p_app);
$$;

create or replace function public.calc_streak(p_uid uuid, p_app text default 'ml')
returns integer
language plpgsql
stable security definer
set search_path to 'public'
as $$
declare d date := public.jkt_today(); n int := 0;
begin
  -- hari ini belum capai target -> api masih hidup, hitung mundur dari kemarin
  if not public.day_ok(p_uid, d, p_app) then d := d - 1; end if;
  while n < 3650 and public.day_ok(p_uid, d, p_app) loop
    n := n + 1; d := d - 1;
  end loop;
  return n;
end $$;

create or replace function public.upload_day(p_day date, p_millis bigint, p_app text default 'ml')
returns void
language plpgsql
security definer
set search_path to 'public'
as $$
declare t date := public.jkt_today();
begin
  if auth.uid() is null then raise exception 'not logged in'; end if;
  if p_app not in ('ml', 'tiktok') then raise exception 'invalid app'; end if;
  if p_day > t + 1 or p_day < t - 8 then return; end if;
  insert into public.daily_play(user_id, day, app, millis)
  values (auth.uid(), p_day, p_app, least(greatest(p_millis, 0), 86400000))
  on conflict (user_id, day, app)
  do update set millis = greatest(public.daily_play.millis, excluded.millis);
end $$;

create or replace function public.restore_streak(p_app text default 'ml')
returns boolean
language plpgsql
security definer
set search_path to 'public'
as $$
declare uid uuid := auth.uid(); t date := public.jkt_today(); used int;
begin
  if uid is null then raise exception 'not logged in'; end if;
  if p_app not in ('ml', 'tiktok') then raise exception 'invalid app'; end if;
  if public.day_ok(uid, t - 1, p_app) or not public.day_ok(uid, t - 2, p_app) then return false; end if;
  -- jatah pulihkan 3x per bulan, dihitung terpisah untuk tiap aplikasi
  select count(*) into used from public.streak_restores
   where user_id = uid and app = p_app
     and day >= date_trunc('month', t::timestamp)::date;
  if used >= 3 then return false; end if;
  insert into public.streak_restores(user_id, day, app) values (uid, t - 1, p_app)
  on conflict do nothing;
  return true;
end $$;

create or replace function public.my_stats(p_app text default 'ml')
returns jsonb
language plpgsql
stable security definer
set search_path to 'public'
as $$
declare
  uid uuid := auth.uid(); t date := public.jkt_today();
  wk date := date_trunc('week', t::timestamp)::date;
  mo date := date_trunc('month', t::timestamp)::date;
  p public.profiles; td bigint; w bigint; m bigint; rk int; used int;
begin
  if uid is null then raise exception 'not logged in'; end if;
  if p_app not in ('ml', 'tiktok') then raise exception 'invalid app'; end if;
  select * into p from public.profiles where id = uid;
  select coalesce(sum(millis) filter (where day = t), 0),
         coalesce(sum(millis) filter (where day >= wk), 0),
         coalesce(sum(millis) filter (where day >= mo), 0)
    into td, w, m
    from public.daily_play
   where user_id = uid and app = p_app and day >= least(wk, mo) and day <= t;
  if w > 0 then
    select 1 + count(*) into rk from (
      select user_id, sum(millis) s from public.daily_play
       where app = p_app and day >= wk and day <= t group by user_id
    ) x where x.s > w;
  end if;
  select count(*) into used from public.streak_restores
   where user_id = uid and app = p_app and day >= mo;
  return jsonb_build_object(
    'display_name', p.display_name, 'username', p.username,
    'today_ms', td, 'week_ms', w, 'month_ms', m,
    'rank', rk,
    'streak', public.calc_streak(uid, p_app),
    'today_ok', public.day_ok(uid, t, p_app),
    'restores_left', greatest(0, 3 - used),
    'can_restore', (not public.day_ok(uid, t - 1, p_app))
                   and public.day_ok(uid, t - 2, p_app) and used < 3
  );
end $$;

create or replace function public.leaderboard(p_limit integer default 50, p_app text default 'ml')
returns jsonb
language sql
stable security definer
set search_path to 'public'
as $$
  with b as (select public.jkt_today() as t),
  r as (
    select d.user_id,
           coalesce(sum(d.millis) filter (where d.day = b.t), 0) as today_ms,
           coalesce(sum(d.millis) filter (where d.day >= date_trunc('week', b.t::timestamp)::date), 0) as week_ms,
           coalesce(sum(d.millis) filter (where d.day >= date_trunc('month', b.t::timestamp)::date), 0) as month_ms
      from public.daily_play d cross join b
     where d.app = p_app
       and d.day >= least(date_trunc('week', b.t::timestamp), date_trunc('month', b.t::timestamp))::date
       and d.day <= b.t
     group by d.user_id
  ),
  k as (
    select rank() over (order by r.week_ms desc) as rk,
           p.display_name, p.username, r.today_ms, r.week_ms, r.month_ms
      from r join public.profiles p on p.id = r.user_id
     where r.week_ms > 0
  )
  select coalesce(jsonb_agg(jsonb_build_object(
           'rank', rk, 'display_name', display_name, 'username', username,
           'today_ms', today_ms, 'week_ms', week_ms, 'month_ms', month_ms
         ) order by rk, username), '[]'::jsonb)
    from (select * from k order by rk, username limit greatest(1, least(p_limit, 100))) q;
$$;

-- guest (belum login) harus bisa lihat leaderboard; fungsi lain butuh login
grant execute on function public.leaderboard(integer, text) to anon, authenticated;
grant execute on function public.upload_day(date, bigint, text) to authenticated;
grant execute on function public.restore_streak(text) to authenticated;
grant execute on function public.my_stats(text) to authenticated;

commit;

-- minta PostgREST membaca ulang skema (supaya RPC baru langsung dikenali)
notify pgrst, 'reload schema';

-- ============================================================================
-- VERIFIKASI (jalankan terpisah setelah di atas sukses; semuanya harus sesuai)
-- ============================================================================
-- Primary key harus (user_id, day, app) di dua tabel:
--   select conrelid::regclass, pg_get_constraintdef(oid)
--     from pg_constraint
--    where conrelid in ('public.daily_play'::regclass, 'public.streak_restores'::regclass)
--      and contype = 'p';
--
-- Data lama harus semuanya app = 'ml':
--   select app, count(*) from public.daily_play group by app;
