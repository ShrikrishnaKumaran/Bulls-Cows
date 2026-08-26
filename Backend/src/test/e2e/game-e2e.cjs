/**
 * End-to-end game engine verification (plan Phase 6).
 *
 * Drives the Spring backend with real socket.io-client instances — the same
 * library the React app uses — so protocol, event names, payload keys and ack
 * shapes are all exercised for real rather than mocked.
 *
 * Requires the app running on :5000 (REST) and :5001 (Socket.IO):
 *   cd Backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
 *
 * Run:  node src/test/e2e/game-e2e.cjs
 * Uses socket.io-client from ../Frontend/node_modules.
 */
const path = require('path');
const { io } = require(path.join(__dirname, '../../../../Frontend/node_modules/socket.io-client'));
const http = require('http');

let pass = 0;
let fail = 0;
const ok = (cond, msg) => {
  if (cond) { pass++; console.log('  PASS ' + msg); }
  else { fail++; console.log('  FAIL ' + msg); }
};

const req = (p, body, token) => new Promise((res, rej) => {
  const data = body ? JSON.stringify(body) : null;
  const headers = { 'Content-Type': 'application/json' };
  if (data) headers['Content-Length'] = Buffer.byteLength(data);
  if (token) headers.Authorization = 'Bearer ' + token;
  const r = http.request({ host: 'localhost', port: 5000, path: p, method: body ? 'POST' : 'GET', headers },
    x => { let s = ''; x.on('data', c => s += c); x.on('end', () => res(s ? JSON.parse(s) : {})); });
  r.on('error', rej);
  if (data) r.write(data);
  r.end();
});

const conn = (token) => new Promise((res, rej) => {
  const s = io('http://localhost:5001', { query: { token }, transports: ['websocket'], reconnection: false, timeout: 8000 });
  s.on('connect', () => res(s));
  s.on('connect_error', e => rej(new Error(e.message)));
  setTimeout(() => rej(new Error('connect timeout')), 9000);
});

const emit = (s, ev, d) => new Promise(res => {
  const t = setTimeout(() => res({ success: false, message: 'ACK TIMEOUT' }), 8000);
  s.emit(ev, d, r => { clearTimeout(t); res(r); });
});

const wait = (s, ev, ms = 8000) => new Promise(res => {
  const t = setTimeout(() => res(null), ms);
  s.once(ev, p => { clearTimeout(t); res(p); });
});

const reg = async () => {
  const u = 'g_' + Date.now() + Math.floor(Math.random() * 999);
  const r = await req('/api/auth/register', { username: u, email: u + '@x.test', password: 'secret123' });
  return { ...r, username: u };
};

const setup = async (difficulty, format) => {
  const a = await reg(), b = await reg();
  const A = await conn(a.accessToken), B = await conn(b.accessToken);
  const code = (await emit(A, 'create-room', { format, digits: 4, difficulty })).room.roomCode;
  await emit(B, 'join-room', code);
  const gs = wait(A, 'game-start');
  await emit(A, 'start-game', code);
  await gs;
  return { a, b, A, B, code };
};

(async () => {
  // ---- 1. Full best-of-1 match ----
  console.log('\n--- best-of-1 match ---');
  let { a, b, A, B, code } = await setup('easy', 1);
  const msA = wait(A, 'match-start'), msB = wait(B, 'match-start');
  const orB = wait(B, 'opponent-ready');
  ok((await emit(A, 'submit-secret', { roomCode: code, secret: '1234' })).success, 'alice secret accepted');
  ok((await orB) !== null, 'bob got opponent-ready');
  ok((await emit(B, 'submit-secret', { roomCode: code, secret: '5678' })).success, 'bob secret accepted');
  const [ms1, ms2] = await Promise.all([msA, msB]);
  ok(ms1 && ms2, 'both got match-start');
  ok(ms1 && [a._id, b._id].includes(ms1.currentTurn), 'match-start names a valid first player');
  ok(ms1 && ms1.timerDuration === null, 'easy mode: no timer');

  const dup = await emit(A, 'submit-secret', { roomCode: code, secret: '4321' });
  ok(dup.success === false && dup.message === 'You have already submitted your secret', 'duplicate secret rejected');

  const first = ms1.currentTurn === a._id ? { s: A, me: a, opp: b, oppSock: B } : { s: B, me: b, opp: a, oppSock: A };
  const target = first.me._id === a._id ? '5678' : '1234';

  console.log('\n--- turn enforcement ---');
  const wrongTurn = await emit(first.oppSock, 'submit-guess', { roomCode: code, guess: '9012' });
  ok(wrongTurn.success === false && wrongTurn.message === 'It is not your turn', 'out-of-turn guess rejected');
  const badGuess = await emit(first.s, 'submit-guess', { roomCode: code, guess: '1123' });
  ok(badGuess.success === false && badGuess.message === 'All digits must be unique', 'invalid guess rejected');

  console.log('\n--- scoring ---');
  const trEvt = wait(first.oppSock, 'turn-result');
  const g1 = await emit(first.s, 'submit-guess', { roomCode: code, guess: '1357' });
  ok(g1.success === true, 'guess accepted');
  const r1 = g1.result;
  ok(r1 && typeof r1.bulls === 'number' && typeof r1.cows === 'number' && typeof r1.shit === 'number', 'result has bulls/cows/shit');
  ok(r1 && r1.bulls + r1.cows + r1.shit === 4, 'components sum to 4');
  ok(r1 && r1.guessNumber === 1, 'guessNumber starts at 1');
  ok(r1 && typeof r1.timestamp === 'string', 'timestamp is ISO string');
  const tr = await trEvt;
  ok(tr && tr.nextTurn === first.opp._id, 'turn-result nextTurn = opponent');
  ok(tr && tr.playerName === first.me.username, 'turn-result carries playerName');

  console.log('\n--- winning guess ends match ---');
  const goA = wait(A, 'game-over'), goB = wait(B, 'game-over');
  await emit(first.oppSock, 'submit-guess', { roomCode: code, guess: '0246' });
  const win = await emit(first.s, 'submit-guess', { roomCode: code, guess: target });
  ok(win.success === true && win.result.bulls === 4, 'winning guess = 4 bulls');
  const [go1, go2] = await Promise.all([goA, goB]);
  ok(go1 && go2, 'both received game-over');
  ok(go1 && go1.winner === first.me._id, 'winner is the guesser');
  ok(go1 && go1.finalScores && go1.finalScores[first.me._id] === 1, 'final score 1');
  ok(go1 && go1.hostId && go1.opponentId, 'game-over carries hostId/opponentId');

  console.log('\n--- stats + match history persisted ---');
  await new Promise(res => setTimeout(res, 1500));
  const winnerToken = first.me._id === a._id ? a.accessToken : b.accessToken;
  const loserToken = first.opp._id === a._id ? a.accessToken : b.accessToken;
  const wp = await req('/api/auth/profile', null, winnerToken);
  const lp = await req('/api/auth/profile', null, loserToken);
  ok(wp.stats.wins === 1 && wp.stats.totalGames === 1, 'winner stats W' + wp.stats.wins + ' T' + wp.stats.totalGames);
  ok(lp.stats.losses === 1 && lp.stats.totalGames === 1, 'loser stats L' + lp.stats.losses + ' T' + lp.stats.totalGames);
  ok(wp.matchHistory.length === 1 && wp.matchHistory[0].result === 'win', 'winner history: win');
  ok(lp.matchHistory.length === 1 && lp.matchHistory[0].result === 'loss', 'loser history: loss');
  ok(wp.matchHistory[0].score === '1-0' && lp.matchHistory[0].score === '0-1', 'scores mirrored ' + wp.matchHistory[0].score + ' / ' + lp.matchHistory[0].score);
  ok(!!wp.matchHistory[0]._id, 'history entry has _id (React key)');
  ok(wp.matchHistory[0].opponentName === first.opp.username, 'opponentName recorded');
  ok(wp.matchHistory[0].digits === 4 && wp.matchHistory[0].format === 1, 'history carries format/digits');
  A.close(); B.close();

  // ---- 2. Round transition (best-of-3) ----
  console.log('\n--- best-of-3 round transition ---');
  ({ a, b, A, B, code } = await setup('easy', 3));
  let ms = wait(A, 'match-start');
  await emit(A, 'submit-secret', { roomCode: code, secret: '1234' });
  await emit(B, 'submit-secret', { roomCode: code, secret: '5678' });
  let m = await ms;
  const cur = m.currentTurn === a._id ? { s: A, id: a._id } : { s: B, id: b._id };
  const targ = cur.id === a._id ? '5678' : '1234';
  const roEvt = wait(A, 'round-over');
  const w = await emit(cur.s, 'submit-guess', { roomCode: code, guess: targ });
  ok(w.success && w.result.bulls === 4, 'round won');
  const ro = await roEvt;
  ok(ro !== null, 'round-over emitted (not game-over)');
  ok(ro && ro.roundWinner === cur.id, 'roundWinner correct');
  ok(ro && ro.nextRound === 2, 'nextRound = 2');
  ok(ro && ro.scores[cur.id] === 1, 'score 1-0');
  const gi = await emit(A, 'game-init', { roomCode: code });
  ok(gi.success && gi.gameState.status === 'SETUP', 'state reset to SETUP for round 2');
  ok(gi.gameState.logs.length === 0, 'logs cleared for new round');
  ok(gi.gameState.roundNumber === 2, 'roundNumber = 2');
  ok(gi.gameState.hostReady === false && gi.gameState.opponentReady === false, 'secrets cleared');
  A.close(); B.close();

  // ---- 3. Hard mode timer ----
  console.log('\n--- hard mode timer ---');
  ({ a, b, A, B, code } = await setup('hard', 1));
  ms = wait(A, 'match-start');
  await emit(A, 'submit-secret', { roomCode: code, secret: '1234' });
  await emit(B, 'submit-secret', { roomCode: code, secret: '5678' });
  m = await ms;
  ok(m && m.timerDuration === 30, 'hard mode timerDuration = 30');
  const tick = await wait(A, 'timer-tick', 5000);
  ok(tick !== null && typeof tick.timeLeft === 'number', 'timer-tick received timeLeft=' + (tick && tick.timeLeft));
  ok(tick && tick.timeLeft < 30 && tick.timeLeft > 24, 'countdown is decreasing');
  A.close(); B.close();

  // ---- 4. Forfeit on leave-room ----
  console.log('\n--- forfeit on leave-room ---');
  ({ a, b, A, B, code } = await setup('easy', 3));
  ms = wait(A, 'match-start');
  await emit(A, 'submit-secret', { roomCode: code, secret: '1234' });
  await emit(B, 'submit-secret', { roomCode: code, secret: '5678' });
  await ms;
  const foB = wait(B, 'game-over');
  await emit(A, 'leave-room', code);
  const fo = await foB;
  ok(fo !== null, 'opponent got game-over on quit');
  ok(fo && fo.winner === b._id, 'quitter loses, opponent wins');
  ok(fo && fo.reason === 'opponent_quit', 'reason = opponent_quit');
  await new Promise(res => setTimeout(res, 1500));
  const bp = await req('/api/auth/profile', null, b.accessToken);
  ok(bp.stats.wins === 1, 'forfeit recorded as a win for the opponent');
  A.close(); B.close();

  // ---- 5. Forfeit on disconnect ----
  console.log('\n--- forfeit on disconnect ---');
  ({ a, b, A, B, code } = await setup('easy', 3));
  ms = wait(A, 'match-start');
  await emit(A, 'submit-secret', { roomCode: code, secret: '1234' });
  await emit(B, 'submit-secret', { roomCode: code, secret: '5678' });
  await ms;
  const dcB = wait(B, 'game-over', 12000);
  A.disconnect();
  const dc = await dcB;
  ok(dc !== null, 'opponent got game-over on disconnect');
  ok(dc && dc.winner === b._id, 'disconnecting player loses');
  ok(dc && dc.reason === 'disconnect', 'reason = disconnect');
  B.close();

  console.log('\n=== ' + pass + ' passed, ' + fail + ' failed ===');
  process.exit(fail ? 1 : 0);
})().catch(e => { console.error('E2E ERROR:', e.message); console.error(e.stack); process.exit(1); });
