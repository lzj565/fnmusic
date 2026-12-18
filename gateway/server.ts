import { createHash, randomBytes } from 'node:crypto';
import { createServer, type IncomingMessage } from 'node:http';
import { mkdir, readFile, rename, unlink, writeFile } from 'node:fs/promises';
import { join } from 'node:path';

const upstream = new URL(process.env.NETEASE_UPSTREAM ?? 'https://netease.lzja.cc:3000/');
const directory = process.env.SESSION_DIR ?? './data';
const lifetime = 30 * 24 * 60 * 60 * 1000;
const random = () => randomBytes(32).toString('hex');
const validKey = (key: string) => /^[a-f0-9]{64}$/.test(key);
const sessionFile = (token: string) =>
  join(directory, createHash('sha256').update(token).digest('hex') + '.json');

type Session = { cookie: string; uid: string; expires: number };
type Login = { key: string; expires: number; nextPoll: number; token?: string };
const logins = new Map<string, Login>();
let creating = 0;

class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function call(path: string, params: Record<string, string> = {}, cookie = '') {
  const url = new URL(path, upstream);
  url.search = new URLSearchParams({ ...params, timestamp: String(Date.now()) }).toString();
  const response = await fetch(url, {
    headers: cookie ? { Cookie: cookie } : {},
    redirect: 'manual',
    signal: AbortSignal.timeout(7000),
  });
  if (response.status === 401 && cookie) throw new ApiError(401, '网易云会话已过期');
  if (response.status === 301 && !response.headers.has('location')) {
    const error = await response.json().catch(() => null);
    if (error?.code === 301) throw new ApiError(401, '请重新扫码登录');
  }
  if (!response.ok) throw new ApiError(502, '网易云服务暂不可用');
  const data = await response.json();
  if (data.code === 301 || data.code === 401) throw new ApiError(401, '请重新扫码登录');
  if (data.code !== 200 && path !== '/login/qr/check') {
    throw new ApiError(502, '网易云请求失败');
  }
  return data;
}

async function profile(cookie: string) {
  const data = await call('/user/account', {}, cookie);
  if (!data.profile?.userId) throw new ApiError(401, '请重新扫码登录');
  return {
    uid: String(data.profile.userId),
    nickname: String(data.profile.nickname ?? ''),
    avatar: String(data.profile.avatarUrl ?? ''),
  };
}

async function authenticate(request: IncomingMessage) {
  const token = (request.headers.authorization ?? '').replace(/^Bearer /, '');
  if (!validKey(token)) throw new ApiError(401, '请先登录');
  const file = sessionFile(token);
  const record = await readFile(file, 'utf8').catch((error) => {
    if (error.code === 'ENOENT') throw new ApiError(401, '请重新扫码登录');
    throw error;
  });
  const session: Session = JSON.parse(record);
  if (session.expires <= Date.now()) throw new ApiError(401, '请重新扫码登录');
  return { file, session };
}

function readOffset(url: URL) {
  const value = url.searchParams.get('offset') ?? '0';
  if (!/^\d{1,7}$/.test(value)) throw new ApiError(400, '分页参数无效');
  return Number(value);
}

const recommendations = {
  'daily-playlists': { path: '/recommend/resource', personal: true, tracks: false },
  'daily-tracks': { path: '/recommend/songs', personal: true, tracks: true },
  playlists: { path: '/personalized', personal: false, tracks: false },
  'new-tracks': { path: '/personalized/newsong', personal: false, tracks: true },
} as const;

function songItem(song: any) {
  return {
    id: String(song.id),
    title: String(song.name ?? ''),
    subtitle: (song.ar ?? song.artists ?? []).map((artist) => artist.name).join(' / '),
    album: String((song.al ?? song.album)?.name ?? ''),
    durationMs: Number(song.dt ?? song.duration ?? 0),
    cover: String((song.al ?? song.album)?.picUrl ?? ''),
    bytes: (song.l ?? song.lMusic)?.br === 128000 ? (song.l ?? song.lMusic).size ?? 0 : 0,
    vip: song.fee === 1 || song.privilege?.fee === 1,
  };
}

async function recommendation(kind: keyof typeof recommendations, request: IncomingMessage) {
  const config = recommendations[kind];
  const cookie = config.personal ? (await authenticate(request)).session.cookie : '';
  const data = await call(config.path, config.personal ? {} : { limit: '20' }, cookie);
  const result = kind === 'daily-tracks' ? data.data?.dailySongs ?? data.recommend
    : kind === 'daily-playlists' ? data.recommend ?? data.data?.recommend : data.result;
  if (!Array.isArray(result)) throw new ApiError(502, '网易云推荐响应异常');
  return {
    items: result.flatMap((item) => {
      const entry = kind === 'new-tracks' ? item.song : item;
      if (!entry || !/^\d{1,20}$/.test(String(entry.id))) return [];
      if (config.tracks) return [songItem(entry)];
      return [{
        id: String(entry.id),
        title: String(entry.name ?? ''),
        cover: String(entry.picUrl ?? ''),
        subtitle: Number.isFinite(entry.trackCount) ? entry.trackCount + ' 首' : '',
      }];
    }),
    next: null,
  };
}

const playlistCache = new Map<string, { expires: number; ids: Promise<string[]> }>();
const PLAYLIST_CACHE_SIZE = 64;
const PLAYLIST_CACHE_TTL = 45_000;

async function playlistIds(id: string, session?: Session) {
  const key = (session?.uid ?? 'public') + ':' + id;
  const cached = playlistCache.get(key);
  if (cached && cached.expires > Date.now()) {
    playlistCache.delete(key);
    playlistCache.set(key, cached);
    return cached.ids;
  }
  playlistCache.delete(key);
  const entry = {
    expires: Date.now() + PLAYLIST_CACHE_TTL,
    ids: call('/playlist/detail', { id }, session?.cookie).then((details) => {
      const ids = details.playlist?.trackIds;
      if (!Array.isArray(ids)) throw new ApiError(502, '歌单曲目响应异常');
      return ids.map((item) => String(item.id));
    }),
  };
  if (playlistCache.size >= PLAYLIST_CACHE_SIZE) {
    playlistCache.delete(playlistCache.keys().next().value!);
  }
  playlistCache.set(key, entry);
  try {
    const ids = await entry.ids;
    if (ids.length > 20_000 && playlistCache.get(key) === entry) playlistCache.delete(key);
    return ids;
  } catch (error) {
    if (playlistCache.get(key) === entry) playlistCache.delete(key);
    throw error;
  }
}

type Membership = { name: string; expires: number };
const membershipCache = new Map<string, { until: number; level: number; packages: Membership[] }>();

async function membership(session: Session) {
  const cached = membershipCache.get(session.uid);
  if (cached && cached.until > Date.now()) return cached;
  const response = await call('/vip/info', { uid: session.uid }, session.cookie);
  const data = response.data;
  if (!data || (data.userId != null && String(data.userId) !== session.uid)
      || !['associator', 'musicPackage', 'redplus'].some(key => Object.hasOwn(data, key))) {
    throw new ApiError(502, '会员信息暂不可用');
  }
  const names = { associator: '黑胶 VIP', musicPackage: '音乐包', redplus: '黑胶 SVIP' };
  const packages = Object.entries(names).flatMap(([key, name]) => {
    const item = data[key];
    const expires = Number(item?.expireTime) || 0;
    return item?.vipCode > 0 && (expires > Date.now() || (!expires && item.rights === true))
      ? [{ name, expires }] : [];
  });
  const expiry = Math.min(...packages.map(item => item.expires || Infinity));
  const result = { level: Number(data.redVipLevel) || 0, packages, until: Math.min(Date.now() + 60_000, expiry) };
  if (membershipCache.size >= 64) membershipCache.delete(membershipCache.keys().next().value!);
  membershipCache.set(session.uid, result);
  return result;
}

async function route(request: IncomingMessage) {
  const url = new URL(request.url ?? '/', 'http://localhost');
  const method = request.method;
  if (url.pathname === '/health' && method === 'GET') return { ok: true };
  if (url.pathname === '/v1/login' && method === 'POST') {
    for (const [id, login] of logins) {
      if (login.expires <= Date.now()) logins.delete(id);
    }
    if (logins.size + creating >= 32) throw new ApiError(429, '扫码请求过多，请稍后重试');
    creating++;
    try {
      const key = (await call('/login/qr/key')).data?.unikey;
      if (!key) throw new ApiError(502, '无法取得扫码凭证');
      const qr = (await call('/login/qr/create', { key, qrimg: 'true' })).data?.qrimg;
      if (typeof qr !== 'string' || !qr.startsWith('data:image/png;base64,') || qr.length > 200000) {
        throw new ApiError(502, '无法取得登录二维码');
      }
      const id = random();
      logins.set(id, { key, expires: Date.now() + 180000, nextPoll: 0 });
      return { id, qr };
    } finally {
      creating--;
    }
  }

  if (url.pathname.startsWith('/v1/login/') && (method === 'POST' || method === 'DELETE')) {
    const id = url.pathname.slice('/v1/login/'.length);
    if (method === 'DELETE') {
      logins.delete(id);
      return { ok: true };
    }
    const login = logins.get(id);
    if (!login || login.expires <= Date.now()) return { state: 'expired' };
    if (login.token) return { state: 'authorized', token: login.token };
    if (login.nextPoll > Date.now()) return { state: 'waiting' };
    login.nextPoll = Infinity;
    try {
      const result = await call('/login/qr/check', { key: login.key });
      if (result.code === 800) {
        logins.delete(id);
        return { state: 'expired' };
      }
      if (result.code === 801) return { state: 'waiting' };
      if (result.code === 802) return { state: 'scanned' };
      if (result.code !== 803 || typeof result.cookie !== 'string' || !result.cookie) {
        throw new ApiError(502, '网易云扫码状态异常');
      }
      const account = await profile(result.cookie);
      if (logins.get(id) !== login) return { state: 'expired' };
      const token = random();
      const file = sessionFile(token);
      await writeFile(file + '.tmp', JSON.stringify({
        cookie: result.cookie, uid: account.uid, expires: Date.now() + lifetime,
      }), { mode: 0o600 });
      await rename(file + '.tmp', file);
      login.token = token;
      return { state: 'authorized', token };
    } finally {
      login.nextPoll = Date.now() + 2000;
    }
  }

  if (url.pathname === '/v1/account' && method === 'GET') {
    const { session } = await authenticate(request);
    const account = await profile(session.cookie);
    if (account.uid !== session.uid) throw new ApiError(401, '请重新扫码登录');
    return account;
  }

  if (url.pathname === '/v1/me' && method === 'GET') {
    const { session } = await authenticate(request);
    const account = await profile(session.cookie);
    if (account.uid !== session.uid) throw new ApiError(401, '请重新扫码登录');
    const vip = await membership(session).catch(() => null);
    return { ...account, membership: vip ? { level: vip.level, packages: vip.packages } : null };
  }

  const group = /^\/v1\/recommendations\/([a-z-]+)$/.exec(url.pathname);
  if (group && method === 'GET' && Object.hasOwn(recommendations, group[1])) {
    return recommendation(group[1] as keyof typeof recommendations, request);
  }

  if (url.pathname === '/v1/playlists' && method === 'GET') {
    const { session } = await authenticate(request);
    const offset = readOffset(url);
    const data = await call('/user/playlist', {
      uid: session.uid, offset: String(offset), limit: '30',
    }, session.cookie);
    if (!Array.isArray(data.playlist)) throw new ApiError(502, '歌单响应异常');
    return {
      items: data.playlist.map((item) => ({
        id: String(item.id),
        title: String(item.name ?? ''),
        cover: String(item.coverImgUrl ?? ''),
        subtitle: String(item.userId) === session.uid ? '自建' : '收藏',
      })),
      next: data.more === true ? offset + 30 : null,
    };
  }

  const tracks = /^\/v1\/playlists\/([0-9]{1,20})\/tracks$/.exec(url.pathname);
  if (tracks && method === 'GET') {
    const session = request.headers.authorization ? (await authenticate(request)).session : undefined;
    const cookie = session?.cookie ?? '';
    const offset = readOffset(url);
    const ids = await playlistIds(tracks[1], session);
    const page = ids.slice(offset, offset + 30);
    const data = page.length ? await call('/song/detail', { ids: page.join(',') }, cookie) : { songs: [] };
    if (!Array.isArray(data.songs)) throw new ApiError(502, '曲目响应异常');
    const songs = new Map(data.songs.map((song) => [String(song.id), song]));
    return {
      items: page.flatMap((id) => {
        const song: any = songs.get(id);
        return song ? [songItem(song)] : [];
      }),
      next: offset + 30 < ids.length ? offset + 30 : null,
    };
  }

  const track = /^\/v1\/tracks\/([0-9]{1,20})\/(audio|lyrics)$/.exec(url.pathname);
  if (track && method === 'GET') {
    const id = track[1];
    if (track[2] === 'lyrics') {
      const data = await call('/lyric', { id });
      return { lyrics: String(data.lrc?.lyric ?? '') };
    }
    const session = request.headers.authorization ? (await authenticate(request)).session : undefined;
    if (url.searchParams.get('vip') === '1') {
      const vip = session ? await membership(session).catch(() => null) : null;
      if (!session || vip?.packages.length === 0) throw new ApiError(422, '需要网易云会员');
    }
    const cookie = session?.cookie ?? '';
    const data = await call('/song/url/v1', { id, level: 'standard' }, cookie);
    const audio = Array.isArray(data.data) ? data.data.find(item => String(item.id) === id) : null;
    if (audio?.freeTrialInfo) throw new ApiError(422, '这首歌仅可试听');
    if (!audio?.url || audio.code !== 200) throw new ApiError(422, '这首歌暂无可播放音源或需会员权限');
    const media = new URL(audio.url);
    if (!['http:', 'https:'].includes(media.protocol) || media.username || media.password) {
      throw new ApiError(502, '音频地址无效');
    }
    media.protocol = 'https:';
    return { url: media.href, bytes: Number(audio.size) || 0, format: String(audio.type ?? '') };
  }

  if (url.pathname === '/v1/session' && method === 'DELETE') {
    const { file } = await authenticate(request);
    await unlink(file).catch((error) => { if (error.code !== 'ENOENT') throw error; });
    return { ok: true };
  }

  throw new ApiError(404, '接口不存在');
}

await mkdir(directory, { recursive: true, mode: 0o700 });
const gateway = createServer(async (request, response) => {
  response.setHeader('Content-Type', 'application/json; charset=utf-8');
  response.setHeader('Cache-Control', 'no-store');
  try {
    response.end(JSON.stringify(await route(request)));
  } catch (error) {
    response.statusCode = error instanceof ApiError ? error.status : 502;
    response.end(JSON.stringify({ message: error instanceof ApiError ? error.message : '服务暂不可用' }));
  }
});

gateway.listen(Number(process.env.PORT ?? 3080), process.env.LISTEN_HOST ?? '127.0.0.1');
