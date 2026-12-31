// Tournament results, standings and persistent elimination brackets.
pages.splice(pages.indexOf('Field schedule'),0,'Full bracket viewer');
pages.splice(pages.length-1,0,'Results & standings');
const originalRender=render;
render=function(){if(!data||!['Results & standings','Full bracket viewer'].includes(view)){originalRender();return}renderNavigation();$('#app').innerHTML=`<div class="titlebar"><div><div class="eyebrow">FROM POOL PLAY TO THE CHAMPIONSHIP</div><h1>${esc(view)}</h1></div></div><div id="body"></div>`;view==='Results & standings'?resultsPage():fullBracket()};
function resultState(){return data.builderResults??={reports:{},brackets:{},order:['wins','h2h','diff','for']}}
function standings(cat, pool){const s=resultState(),games=(pool?.games ?? data.games.filter(g=>g.categoryId===cat&&(!g.builderBracket||g.builderFormat==='roundRobin'))).filter(g=>s.reports[g.id]);let rows=data.teams.filter(t=>t.categoryId===cat&&(!pool||pool.teams.has(t.id))).map(t=>{let r={id:t.id,name:t.name,wins:0,losses:0,ties:0,for:0,against:0};for(const g of games){if(![g.homeTeamId,g.awayTeamId].includes(t.id))continue;const x=s.reports[g.id],home=g.homeTeamId===t.id,a=home?x.home:x.away,b=home?x.away:x.home;r.for+=a;r.against+=b;r[a>b?'wins':a<b?'losses':'ties']++}r.diff=r.for-r.against;return r});
function rank(group,depth){if(group.length<2||depth>=s.order.length)return group.sort((a,b)=>a.name.localeCompare(b.name));const key=s.order[depth],ids=new Set(group.map(r=>r.id));const val=r=>key!=='h2h'?r[key]:games.filter(g=>ids.has(g.homeTeamId)&&ids.has(g.awayTeamId)).reduce((n,g)=>{const x=s.reports[g.id];return n+((g.homeTeamId===r.id&&x.home>x.away)||(g.awayTeamId===r.id&&x.away>x.home)?1:0)},0);const buckets=new Map();for(const r of group){let v=val(r);if(!buckets.has(v))buckets.set(v,[]);buckets.get(v).push(r)}return [...buckets].sort((a,b)=>b[0]-a[0]).flatMap(([,rs])=>rank(rs,depth+1))}return rank(rows,0)}
function categoryChooser(){return `<label>Division & category<select onchange="bracketCategory=this.value;render()">${data.categories.map(c=>`<option value="${esc(c.id)}" ${c.id===bracketCategory?'selected':''}>${esc(groupName({divisionId:c.divisionId,categoryId:c.id}))}</option>`).join('')}</select></label>`}
function currentCategory(){if(!data.categories.some(c=>c.id===bracketCategory))bracketCategory=data.categories[0]?.id;return bracketCategory}
function resultsPage(){const cat=currentCategory();if(!cat){$('#body').innerHTML='<p>Add categories and teams first.</p>';return}const s=resultState(),labels={wins:'Most wins',h2h:'Head-to-head wins among tied teams',diff:'Point differential (for − against)',for:'Points for',against:'Points against (fewest)'};$('#body').innerHTML=`<div class="card">${categoryChooser()}<h2>Standings & playoff seeding</h2><p>Confirmed pool and Round Robin game results count. Head-to-head compares games within the tied group. Teams still tied after all criteria appear alphabetically; review these before seeding.</p><label>Tiebreaker order<select onchange="resultState().order=this.value.split(',');save();render()"><option value="wins,h2h,diff,for" ${s.order.join(',')==='wins,h2h,diff,for'?'selected':''}>Wins → head-to-head → differential → points for</option><option value="wins,diff,h2h,for" ${s.order.join(',')==='wins,diff,h2h,for'?'selected':''}>Wins → differential → head-to-head → points for</option><option value="wins,diff,for,h2h" ${s.order.join(',')==='wins,diff,for,h2h'?'selected':''}>Wins → differential → points for → head-to-head</option></select></label><div class="tablewrap"><table><tr><th>SEED</th><th>TEAM</th><th>W</th><th>L</th><th>T</th><th>FOR</th><th>AGAINST</th><th>+/−</th></tr>${standings(cat).map((r,i)=>`<tr><td>${i+1}</td><td>${esc(r.name)}</td>${['wins','losses','ties','for','against','diff'].map(k=>`<td>${r[k]}</td>`).join('')}</tr>`).join('')}</table></div>${typeof seedPlayoffsControl==='function'?seedPlayoffsControl(cat):''}<button onclick="go('Full bracket viewer')">Open full bracket →</button></div><div class="card"><h2>Full game reports</h2><p>Post reports in Full bracket viewer. Saved reports can be viewed and copied here.</p>${data.games.filter(g=>g.categoryId===cat).map(g=>`<div class="listrow"><div><b>${esc(g.homeTeamName)} vs ${esc(g.awayTeamName)}</b><small>${g.builderFormat==='roundRobin'?'Round Robin':g.builderBracket?'Playoff':'Pool'} · ${new Date(g.scheduledTimeMillis).toLocaleString()} · ${s.reports[g.id]?s.reports[g.id].home+' – '+s.reports[g.id].away:'Awaiting report'}</small></div>${reportViewButton(g)}</div>`).join('')||'<p>Schedule games first.</p>'}</div>`}
function normalizeReportName(value) {
  return String(value ?? '').normalize('NFKC').toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
}

function reportIdentity(text) {
  let report;
  try { report = JSON.parse(text); } catch {}
  const ids = [report?.gameId, report?.gameCode, report?.game?.id, report?.game?.code,
    ...Array.from(text.matchAll(/^\s*game\s*(?:id|code)\s*[:=#]\s*([^\r\n]+)$/gim), match => match[1])]
    .filter(value => value != null).map(value => String(value).trim());
  const codes = [...new Set(ids.filter(Boolean))];
  if (ids.length && codes.length !== 1) throw Error('The report must contain one consistent game code.');
  return {report, code:codes[0]};
}

const exactFieldName = (actual, expected) => String(actual ?? '').trim() === String(expected ?? '').trim();
function reportTitleSlot(title) {
  const parts = title.replace(/^(?:GAME TIME — )?GAME REPORT(?: — |$)/i, '').split(' — ');
  const time = parts.pop();
  return parts.length && /\b\d{4}-\d{2}-\d{2}\b/.test(time) ? {field:parts.join(' — '), time} : null;
}
function reportTitleMatches(title, game) {
  const slot = reportTitleSlot(title);
  if (!slot) return false;
  const name = data.fields.find(field => field.id === game.fieldId)?.name;
  if (!name) return false;
  const kickoff = new Date(game.scheduledTimeMillis);
  const date = slot.time.match(/\b\d{4}-\d{2}-\d{2}\b/)?.[0];
  if (!date || date !== localDate(kickoff.getTime()).slice(0, 10)) return false;
  const hours = kickoff.getHours();
  const minutes = String(kickoff.getMinutes()).padStart(2, '0');
  const meridiem = hours < 12 ? 'A' : 'P';
  const localTime = new RegExp(
    String.raw`(?<![\w:])(?:0?${hours % 12 || 12}:${minutes}(?::[0-5]\d)?\s*${meridiem}\.?\s*M\.?|0?${hours}:${minutes}(?::[0-5]\d)?(?!\s*[AP]\.?\s*M))(?![\w:])`, 'i');
  return exactFieldName(slot.field, name) && localTime.test(slot.time);
}

function reportScores(text, report, game, title) {
  const wrongTeams = 'The report teams conflict with the scheduled teams.';
  const lines = report ? [] : text.split(/\r?\n/);
  const matchup = lines.find(line => /\s+(?:vs\.?|versus)\s+/i.test(line) && line !== title);
  const expectedNames = ['home', 'away'].map(side => normalizeReportName(game[side + 'TeamName']));
  if (matchup) {
    const names = matchup.split(/\s+(?:vs\.?|versus)\s+/i).map(name =>
      normalizeReportName(name.replace(/^\s*(?:matchup|game)\s*:\s*/i, '')));
    if (names.length !== 2 || !expectedNames.every(name => names.includes(name))) throw Error(wrongTeams);
  }
  const knownNames = [...new Set(data.games.flatMap(game =>
    ['homeTeamName', 'awayTeamName'].map(key => normalizeReportName(game[key]))))]
    .filter(Boolean).sort((a,b) => b.length - a.length);
  let matchupText = ' ' + normalizeReportName(matchup ?? title) + ' ';
  if (/\s+(?:vs\.?|versus)\s+/i.test(matchup ?? title)) {
    for (const name of knownNames) {
      const token = ' ' + name + ' ';
      if (!matchupText.includes(token)) continue;
      if (!expectedNames.includes(name)) throw Error(wrongTeams);
      matchupText = matchupText.replaceAll(token, '  ');
    }
  }

  const namedScores = lines.map(line => line.match(/^\s*(.+?)\s*(?:[:=–—]|\s+-\s+|\s+score\s+)\s*(\d+)\s*$/i)).filter(Boolean);
  return ['home', 'away'].map((side, index) => {
    const expectedName = expectedNames[index];
    const id = report?.[side + 'TeamId'] ?? report?.[side + 'Team']?.id;
    const sideName = new RegExp(String.raw`^\s*${side}(?:\s+team(?:\s+name)?)?\s*[:=]\s*(.+)$`, 'i');
    const names = [report?.[side + 'TeamName'] ?? report?.[side + 'Team']?.name,
      ...lines.map(line => line.match(sideName)?.[1])]
      .filter(value => value != null);
    if ((id != null && String(id) !== String(game[side + 'TeamId'])) ||
        names.some(name => normalizeReportName(name) !== expectedName)) throw Error(wrongTeams);

    const scoreKey = 'score' + side[0].toUpperCase() + side.slice(1);
    const sideScore = new RegExp(String.raw`^${side}(?: team)?(?: final)? score$`);
    const labelScore = namedScores.filter(([,name]) =>
      normalizeReportName(name) === expectedName || sideScore.test(normalizeReportName(name)));
    const scores = [report?.[side + 'Score'] ?? report?.[scoreKey], ...labelScore.map(match => match[2]),
      ...lines.map(line => {
        const bareScore = line.match(/^\s*(.+?)\s+(\d+)\s*$/);
        return bareScore && normalizeReportName(bareScore[1]) === expectedName ? bareScore[2] : null;
      })]
      .filter(value => value != null).map(value => /^\d+$/.test(String(value)) ? Number(value) : NaN);
    if (!scores.length || scores.some(score => !Number.isSafeInteger(score) || score !== scores[0])) {
      throw Error('The report needs one clear final score for each scheduled team.');
    }
    return scores[0];
  });
}

function reportViewButton(game) {
  if (!data.builderResults?.reports?.[game.id]) return '';
  return `<button class="small" type="button" data-game-id="${esc(game.id)}" onclick="viewGameReport(this.dataset.gameId)">View report</button>`;
}

function gameReportSummary(game) {
  const report = data.builderResults?.reports?.[game.id];
  return report ? `<span>${report.home} – ${report.away}</span> ${reportViewButton(game)}` : '';
}

function viewGameReport(id) {
  const game = data.games.find(game => game.id === id);
  const report = data.builderResults?.reports?.[id];
  const dialog = $('#dialog');
  dialog.innerHTML = `<h2>${esc(game.homeTeamName)} ${report.home} – ${report.away} ${esc(game.awayTeamName)}</h2>
    <label>Saved game report<textarea id="reporttext" rows="10" readonly>${esc(report.text)}</textarea></label>
    <div class="actions"><button onclick="copyReport()">Copy full report</button><button onclick="this.closest('dialog').close()">Close</button></div>`;
  dialog.showModal();
}
function saveGameReport(game, text, home, away) {
  if (![home, away].every(score => Number.isSafeInteger(score) && score >= 0)) {
    throw Error('Enter non-negative whole-number scores.');
  }
  if (game.builderBracket && game.builderFormat !== 'roundRobin' && home === away) {
    throw Error('A playoff game needs a winner.');
  }
  const now = Date.now();
  resultState().reports[game.id] = {text, home, away, confirmedAt:now};
  game.status = 'COMPLETED';
  game.updatedAtMillis = now;
  if (game.builderBracket) syncBrackets(game.builderBracket);
}

function postScheduleReport(text) {
  text = text.trim();
  if (!text) throw Error('Paste a complete game report.');
  const {report, code} = reportIdentity(text);
  const halftime = report?.status === 'HALFTIME';
  if (halftime && (!Number.isSafeInteger(report.scheduledTimeMillis) ||
      typeof report.fieldName !== 'string' || !report.fieldName.trim() ||
      ![report.homeTeamName, report.awayTeamName].every(name => typeof name === 'string' && name.trim()) ||
      ![report.homeScore, report.awayScore].every(score => Number.isSafeInteger(score) && score >= 0))) {
    throw Error('A halftime report needs scheduled kickoff, field, both teams and scores.');
  }
  if (/^STATUS:\s*(?:UNFINISHED|SUSPENDED)\b/im.test(text) || report?.isUnfinished === true ||
      /^(?:UNFINISHED|SUSPENDED|IN_PROGRESS)$/i.test(String(report?.status ?? ''))) {
    throw Error('Post a final game report.');
  }
  const firstLine = text.split(/\r?\n/, 1)[0];
  const title = String(report?.title ?? text.match(/^title\s*:\s*(.+)$/im)?.[1] ?? firstLine);
  const fieldName = report?.fieldName ?? text.match(/^Field:\s*([^\r\n]+)$/im)?.[1];
  const exactKickoff = report?.scheduledTimeMillis ?? text.match(/^Scheduled Time Millis:[ \t]*([^\r\n]+)/im)?.[1];
  const humanKickoff = report?.scheduledKickoff ?? text.match(/^Scheduled (?:Kickoff|Start):[ \t]*([^\r\n]+)/im)?.[1];
  const parsedKickoff = humanKickoff == null ? null : Date.parse(String(humanKickoff).replace(/\b([ap])\s*\.?\s*m\.?/gi, '$1M'));
  const kickoff = exactKickoff == null ? parsedKickoff : Number(exactKickoff);
  const minute = value => Math.floor(value / 60000);
  const matchesKickoff = game => exactKickoff == null
    ? Number.isFinite(kickoff) && minute(kickoff) === minute(game.scheduledTimeMillis)
    : Number.isFinite(kickoff) && kickoff === Number(game.scheduledTimeMillis);
  const matches = data.games.filter(game => code
    ? [game.id, game.gameCode, game.code].some(value => value != null && String(value) === code)
    : halftime ? matchesKickoff(game) && exactFieldName(fieldName, data.fields.find(f => f.id === game.fieldId)?.name)
    : (kickoff != null || fieldName != null || report?.fieldId != null
        ? matchesKickoff(game) &&
          (report?.fieldId != null ? String(report.fieldId) === String(game.fieldId)
            : Boolean(fieldName) && exactFieldName(fieldName, data.fields.find(f => f.id === game.fieldId)?.name))
        : reportTitleMatches(title, game)));
  if (!matches.length) {
    throw Error('No scheduled game matches this report. Open the tournament containing the report’s teams, field and scheduled kickoff, then try again.');
  }
  if (matches.length > 1) throw Error('This report matches multiple games. Include the exact game code.');
  const [game] = matches;
  if (game.reservation && (!game.homeTeamId || !game.awayTeamId)) throw Error('This playoff game is waiting for its teams.');
  if ((code && reportTitleSlot(title) && !reportTitleMatches(title, game)) ||
      (report?.tournamentId != null && String(report.tournamentId) !== String(data.tournament.id)) ||
      (report?.fieldId != null && String(report.fieldId) !== String(game.fieldId)) ||
      (kickoff != null && !matchesKickoff(game)) ||
      (exactKickoff != null && humanKickoff != null &&
        (!Number.isFinite(parsedKickoff) || minute(kickoff) !== minute(parsedKickoff))) ||
      (fieldName != null && !exactFieldName(fieldName, data.fields.find(f => f.id === game.fieldId)?.name))) {
    throw Error('The report details conflict with the scheduled game.');
  }
  const [home, away] = reportScores(text, report, game, title);
  const existing = data.builderResults?.reports?.[game.id];
  if (existing || game.status === 'COMPLETED') {
    if (halftime) throw Error('This game is already final. Its saved score was kept.');
    if (existing?.home === home && existing?.away === away) {
      if (Array.isArray(report?.log) && report.log.some(event => typeof event?.type === 'string')) {
        let priorLog;
        try { priorLog = JSON.parse(existing.text).log; } catch {}
        if (!Array.isArray(priorLog) || !priorLog.some(event => typeof event?.type === 'string')) {
          existing.text = text;
          save();
          return 'Updated stats: ' + game.homeTeamName + ' vs ' + game.awayTeamName;
        }
      }
      return 'This report was already posted.';
    }
    throw Error('This game already has a result. Its saved score was kept.');
  }
  if (halftime) {
    const prior = data.builderResults?.halftime?.[game.id];
    const reportedAt = Number.isSafeInteger(report.reportedAtMillis) ? report.reportedAtMillis : null;
    if (prior) {
      if (prior.home === home && prior.away === away) return 'This halftime report was already posted.';
      if (reportedAt == null || prior.reportedAt == null || reportedAt <= prior.reportedAt) {
        throw Error('A newer halftime score is already saved.');
      }
    }
    (resultState().halftime ??= {})[game.id] = { home, away, reportedAt };
    game.status = 'IN_PROGRESS';
    save();
    return 'Halftime: ' + game.homeTeamName + ' vs ' + game.awayTeamName;
  }
  saveGameReport(game, text, home, away);
  if (view === 'Full bracket viewer') bracketCategory = game.categoryId;
  save();
  return 'Completed: ' + game.homeTeamName + ' vs ' + game.awayTeamName;
}

function submitBracketReport(form) {
  try {
    const message = postScheduleReport(form.elements.report.value);
    render();
    $('#bracket-report-status').textContent = message;
  } catch (error) {
    const status = $('#bracket-report-status');
    status.className = 'error';
    status.textContent = error.message;
  }
}
async function copyReport(){try{await navigator.clipboard.writeText($('#reporttext').value);toast('Full report copied')}catch{$('#reporttext').select();toast('Select Copy from your device menu.')}}
function createPlayoff(){const cat=currentCategory(),rows=standings(cat);if(rows.length<2)return toast('At least two teams are needed.');if(resultState().brackets[cat]&&!confirm('Replace this bracket? Its playoff games and reports will be removed.'))return;modal('Seed full playoff bracket',input('First playoff kickoff','start',localDate(Date.now()),'datetime-local','required')+input('Game window (minutes)','slot',35,'number','min="1" required')+`<label class="full">Seed order — one team per line. Reorder to resolve remaining ties.<textarea name="seeds" style="min-height:180px">${esc(rows.map(r=>r.name).join('\n'))}</textarea></label><p class="full">Seeds are copied from current pool standings. Once created, this bracket keeps its seed order when pool results change.</p>`,f=>{const names=f.seeds.split('\n').map(n=>n.trim()).filter(Boolean),ts=names.map(n=>rows.find(r=>r.name===n));if(ts.length!==rows.length||ts.some(t=>!t)||new Set(ts.map(t=>t.id)).size!==rows.length)throw Error('List each team exactly once using its full name.');if(new Set(rows.map(r=>r.name)).size!==rows.length)throw Error('Give teams unique names before seeding.');const old=data.games.filter(g=>g.builderBracket===cat);data.games=data.games.filter(g=>g.builderBracket!==cat);old.forEach(g=>delete resultState().reports[g.id]);let size=2;while(size<ts.length)size*=2;let order=[1,2];while(order.length<size){const sum=order.length*2+1;order=order.flatMap(n=>[n,sum-n])}const rounds=[];for(let count=size/2;count>=1;count/=2)rounds.push(Array.from({length:count},()=>({gameId:null})));resultState().brackets[cat]={seeds:ts.map(t=>t.id),order,rounds,start:new Date(f.start).getTime(),slot:+f.slot};syncBrackets()})}
function syncBrackets(){for(const [cat,b] of Object.entries(resultState().brackets)){let previous=[];b.rounds.forEach((round,r)=>{const next=[];round.forEach((m,i)=>{const pair=r===0?[b.seeds[b.order[i*2]-1]||null,b.seeds[b.order[i*2+1]-1]||null]:[previous[i*2],previous[i*2+1]];const ready=r===0||pair.every(x=>x!==undefined);let g=data.games.find(g=>g.id===m.gameId);if(g&&(!ready||g.homeTeamId!==pair[0]||g.awayTeamId!==pair[1])){data.games=data.games.filter(x=>x.id!==g.id);delete resultState().reports[g.id];g=null;m.gameId=null}m.pair=pair;if(!ready){next.push(undefined);return}if(!pair[0]||!pair[1]){next.push(pair[0]||pair[1]||null);return}if(!g){const a=data.teams.find(t=>t.id===pair[0]),c=data.teams.find(t=>t.id===pair[1]);if(!a||!c||!data.fields.length){next.push(undefined);return}const windows=Math.ceil(b.rounds[0].length/data.fields.length)+1;g=gameRecord(data,a,c,data.fields[i%data.fields.length],b.start+(r*windows+Math.floor(i/data.fields.length))*b.slot*60000);g.builderBracket=cat;data.games.push(g);m.gameId=g.id}const x=resultState().reports[g.id];next.push(x?(x.home>x.away?pair[0]:x.home<x.away?pair[1]:undefined):undefined)});previous=next});b.champion=previous[0]}}
function fullBracket(){const cat=currentCategory();if(!cat){$('#body').innerHTML='<p>Add categories and teams first.</p>';return}syncBrackets();const b=resultState().brackets[cat];$('#body').innerHTML=`<div class="card"><div class="forms">${categoryChooser()}</div><p>Both sides meet at the championship. Post completed game reports in Full bracket viewer. Byes advance automatically; confirmed winners feed the next round. Correcting a winner clears affected later results.</p><div class="row"><button class="yellow" onclick="createPlayoff()">${b?'Rebuild':'Create'} bracket from standings</button><button onclick="go('Results & standings')">Standings / reports</button><button onclick="window.print()">Print full bracket</button></div></div>${b?`<label class="card">Bracket zoom — reduce to see both sides together<input type="range" min="25" max="100" value="65" oninput="document.querySelector('.full-bracket').style.zoom=this.value/100"></label><div class="bracket-scroll"><div class="full-bracket" style="zoom:.65">${bracketColumns(b,false)}<div class="final-column"><h2>CHAMPIONSHIP</h2>${matchCard(b.rounds.at(-1)[0])}<h3>🏆 ${esc(data.teams.find(t=>t.id===b.champion)?.name||'Champion to be decided')}</h3></div>${bracketColumns(b,true)}</div></div>`:'<div class="empty">Create your bracket after reviewing pool standings and seed order.</div>'}`;save()}
function matchCard(m){const r=resultState().reports[m.gameId],g=data.games.find(g=>g.id===m.gameId);return `<div class="match ${r?'finished':''}">${(m.pair||[]).map((id,i)=>`<div>${esc(data.teams.find(t=>t.id===id)?.name||(id===null?'BYE':'Awaiting winner'))}<b>${r?(i?r.away:r.home):''}</b></div>`).join('')}${g?`<small>${new Date(g.scheduledTimeMillis).toLocaleString()} · ${esc(data.fields.find(f=>f.id===g.fieldId)?.name)}</small>${reportViewButton(g)}`:''}</div>`}
function bracketColumns(b,right){let rounds=b.rounds.slice(0,-1).map((round,r)=>`<section class="bracket-round"><h3>${r===b.rounds.length-2?'Semifinal':'Round '+(r+1)}</h3><div class="round-games">${round.slice(right?round.length/2:0,right?round.length:round.length/2).map(matchCard).join('')}</div></section>`);if(right)rounds.reverse();return rounds.join('')}
render();

