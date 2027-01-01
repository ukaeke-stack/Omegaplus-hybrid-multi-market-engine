"""No-key public football fixture fallbacks. Never invent kickoff times."""
from __future__ import annotations
import asyncio, hashlib, re, time
from datetime import date, datetime, timedelta, timezone
from typing import Any
import httpx

OPENLIGA = "https://api.openligadb.de"
OPENFOOTBALL = "https://raw.githubusercontent.com/openfootball/football.json/master"
SPORTSCORE = "https://sportscore.com/api/widget/matches/"
COMPETITIONS: dict[str, dict[str, Any]] = {
 "39":{"name":"Premier League","hints":("premier league",),"file":"en.1.json"},
 "40":{"name":"Championship","hints":("championship",),"file":"en.2.json"},
 "78":{"name":"Bundesliga","hints":("bundesliga",),"file":"de.1.json"},
 "79":{"name":"2. Bundesliga","hints":("2 bundesliga",),"file":"de.2.json"},
 "140":{"name":"La Liga","hints":("la liga","laliga","primera division"),"file":"es.1.json"},
 "135":{"name":"Serie A","hints":("serie a",),"file":"it.1.json"},
 "61":{"name":"Ligue 1","hints":("ligue 1",),"file":"fr.1.json"},
 "88":{"name":"Eredivisie","hints":("eredivisie",),"file":"nl.1.json"},
 "94":{"name":"Primeira Liga","hints":("primeira liga","liga portugal"),"file":"pt.1.json"},
 "2":{"name":"UEFA Champions League","hints":("champions league",),"file":None},
 "3":{"name":"UEFA Europa League","hints":("europa league",),"file":None},
}
_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_CACHE_LOCK = asyncio.Lock()
CACHE_SECONDS = 60

def _season_start(day: date) -> int:
 return day.year if day.month >= 7 else day.year - 1

def _window(day: str|None, start: str|None, end: str|None) -> tuple[date,date]:
 try:
  if day:
   d=date.fromisoformat(day); return d,d
  a=date.fromisoformat(start) if start else datetime.now(timezone.utc).date()-timedelta(days=1)
  b=date.fromisoformat(end) if end else datetime.now(timezone.utc).date()+timedelta(days=7)
 except ValueError as exc:
  raise ValueError("Fixture dates must use YYYY-MM-DD.") from exc
 if b<a or (b-a).days>31: raise ValueError("Fixture date range must be ordered and no longer than 31 days.")
 return a,b

def _inside(value: str|None, start: date, end: date) -> bool:
 if not value or len(value)<10: return False
 try: d=date.fromisoformat(value[:10])
 except ValueError: return False
 return start<=d<=end

def _comp(name: str):
 normalized=re.sub(r"[^a-z0-9]+"," ",(name or "").lower()).strip()
 for cid,meta in sorted(COMPETITIONS.items(),key=lambda pair:len(pair[1]["name"]),reverse=True):
  if any(h in normalized for h in meta["hints"]): return cid,meta
 return None,None

def normalize_openligadb_match(m: dict[str,Any]) -> dict[str,Any]|None:
 home=(m.get("team1") or {}).get("teamName") or ""; away=(m.get("team2") or {}).get("teamName") or ""
 mid=m.get("matchID"); league=m.get("leagueName") or ""
 cid,meta=_comp(league)
 if not mid or not home.strip() or not away.strip() or not cid: return None
 finished=bool(m.get("matchIsFinished"))
 results=m.get("matchResults") or []
 final=sorted(results,key=lambda r:int(r.get("resultTypeID") or 0),reverse=True)[0] if results and finished else {}
 hg,ag=final.get("pointsTeam1"),final.get("pointsTeam2")
 if not isinstance(hg,int) or not isinstance(ag,int): hg=ag=None
 raw_utc=m.get("matchDateTimeUTC")
 kickoff=None
 if raw_utc:
  try:
   parsed=datetime.fromisoformat(str(raw_utc).replace("Z","+00:00"))
   if parsed.tzinfo is not None: kickoff=str(raw_utc)
  except ValueError:
   pass
 if kickoff is None:
  local_value=m.get("matchDateTime")
  kickoff=str(local_value)[:10] if local_value else None
 return {"fixture":{"id":int(mid),"date":kickoff,"timestamp":None,"timezone":m.get("timeZoneID"),"venue":{"name":(m.get("location") or {}).get("locationStadium") or "TBD"},"status":{"long":"Match Finished" if finished else "Not Started","short":"FT" if finished else "NS","elapsed":None}},
 "league":{"id":int(cid),"name":league or meta["name"],"country":"","season":int(m.get("leagueSeason") or 0),"round":(m.get("group") or {}).get("groupName")},
 "teams":{"home":{"id":(m.get("team1") or {}).get("teamId"),"name":home,"winner":hg is not None and ag is not None and hg>ag},"away":{"id":(m.get("team2") or {}).get("teamId"),"name":away,"winner":hg is not None and ag is not None and ag>hg}},
 "goals":{"home":hg,"away":ag},"score":{"halftime":{"home":None,"away":None},"fulltime":{"home":hg,"away":ag}},
 "_source":"OpenLigaDB","_source_id":str(mid),"_time_precision":"timestamp" if kickoff and "T" in kickoff else "date_only","_competition_id":cid}

def normalize_openfootball_match(m: dict[str,Any], cid: str, name: str, season: int) -> dict[str,Any]|None:
 home=(m.get("team1") or "").strip(); away=(m.get("team2") or "").strip(); day=(m.get("date") or "").strip()
 if not home or not away or not re.fullmatch(r"\d{4}-\d{2}-\d{2}",day): return None
 ident="|".join((cid,day,home.casefold(),away.casefold()))
 fid=int(hashlib.sha256(ident.encode()).hexdigest()[:7],16) + 1
 score=m.get("score"); ft=(score.get("ft") or []) if isinstance(score,dict) else []
 hg=ft[0] if len(ft)>1 and isinstance(ft[0],int) else None
 ag=ft[1] if len(ft)>1 and isinstance(ft[1],int) else None
 done=hg is not None and ag is not None
 return {"fixture":{"id":fid,"date":day,"timestamp":None,"timezone":None,"venue":{"name":"TBD"},"status":{"long":"Match Finished" if done else "Kickoff time not published","short":"FT" if done else "NS","elapsed":None}},
 "league":{"id":int(cid),"name":name,"country":"","season":season,"round":m.get("round")},
 "teams":{"home":{"id":None,"name":home,"winner":done and hg>ag},"away":{"id":None,"name":away,"winner":done and ag>hg}},
 "goals":{"home":hg,"away":ag},"score":{"halftime":{"home":None,"away":None},"fulltime":{"home":hg,"away":ag}},
 "_source":"OpenFootball","_source_id":str(fid),"_time_precision":"date_only","_competition_id":cid}

async def _openliga(client: httpx.AsyncClient, season: int, start: date, end: date, league: str|None):
 try:
  r=await client.get(f"{OPENLIGA}/getavailableleagues/{season}"); r.raise_for_status(); rows=r.json()
  selected_by_comp={}
  for row in rows if isinstance(rows,list) else []:
   # The catalog mixes football, women's football, ice hockey and test leagues.
   sport=(row.get("sport") or {}).get("sportName") or ""
   if "football" not in sport.lower(): continue
   cid,_=_comp(row.get("leagueName") or "")
   if row.get("leagueShortcut") and cid and (not league or cid==str(league)) and cid not in selected_by_comp:
    selected_by_comp[cid]=(str(row["leagueShortcut"]),str(row.get("leagueName") or ""))
  selected=list(selected_by_comp.values())
  async def one(shortcut: str):
   try:
    res=await client.get(f"{OPENLIGA}/getmatchdata/{shortcut}/{season}"); res.raise_for_status()
    payload=res.json()
    if not isinstance(payload,list): return []
    return [v for m in payload if _inside(m.get("matchDateTimeUTC") or m.get("matchDateTime"),start,end) if (v:=normalize_openligadb_match(m))]
   except (httpx.HTTPError,ValueError): return []
  batches=await asyncio.gather(*(one(shortcut) for shortcut,_ in selected[:12]))
  return [v for batch in batches for v in batch],None
 except (httpx.HTTPError,ValueError) as exc: return [],f"OpenLigaDB unavailable ({type(exc).__name__})"

def normalize_sportscore_match(m: dict[str, Any]) -> dict[str, Any] | None:
 home=(m.get("home") or "").strip(); away=(m.get("away") or "").strip()
 if not home or not away: return None
 raw_time=(m.get("time") or "").strip()
 kickoff=None
 if raw_time:
  try:
   parsed=datetime.fromisoformat(raw_time.replace("Z","+00:00"))
   if parsed.tzinfo is not None: kickoff=raw_time
  except ValueError:
   pass
 if not kickoff: return None
 status=(m.get("status") or "").lower()
 status_text=(m.get("status_text") or "").strip()
 lower_text=status_text.lower()
 if status=="finished": short="FT"
 elif status=="live":
  if "extra time" in lower_text: short="ET"
  elif "1st half" in lower_text: short="1H"
  elif "2nd half" in lower_text: short="2H"
  elif "half time" in lower_text: short="HT"
  elif "penalt" in lower_text: short="P"
  else: short="LIVE"
 elif "postpon" in lower_text: short="PST"
 elif "cancel" in lower_text: short="CANC"
 else: short="NS"
 def score(value: Any) -> int | None:
  try: return int(value) if value is not None and str(value).strip()!="" else None
  except (TypeError,ValueError): return None
 hg,ag=score(m.get("home_score")),score(m.get("away_score"))
 slug=(m.get("url") or "").strip()
 ident="|".join((slug,raw_time,home.casefold(),away.casefold()))
 fid=int(hashlib.sha256(ident.encode()).hexdigest()[:7],16)+1
 comp=(m.get("competition") or "Football").strip()
 country=(m.get("country") or "").strip()
 league_id=int(hashlib.sha256(comp.casefold().encode()).hexdigest()[:7],16)+1
 return {"fixture":{"id":fid,"date":kickoff,"timestamp":int(datetime.fromisoformat(kickoff.replace("Z","+00:00")).timestamp()),"timezone":"UTC","venue":{"name":"TBD"},"status":{"long":status_text or status.title() or "Unknown","short":short,"elapsed":score(m.get("live_minute"))}},
 "league":{"id":league_id,"name":comp,"country":country,"season":int(kickoff[:4]),"round":None},
 "teams":{"home":{"id":None,"name":home,"winner":hg is not None and ag is not None and hg>ag},"away":{"id":None,"name":away,"winner":hg is not None and ag is not None and ag>hg}},
 "goals":{"home":hg,"away":ag},"score":{"halftime":{"home":None,"away":None},"fulltime":{"home":hg,"away":ag}},
 "_source":"SportScore","_source_id":slug or str(fid),"_time_precision":"timestamp","_competition_id":None}

async def _sportscore(client: httpx.AsyncClient, start: date, end: date):
 try:
  r=await client.get(SPORTSCORE,params={"sport":"football","limit":50,"src":"omegaplus-hybrid"})
  r.raise_for_status()
  payload=r.json()
  rows=payload.get("matches",[]) if isinstance(payload,dict) else []
  items=[]
  for match in rows if isinstance(rows,list) else []:
   item=normalize_sportscore_match(match)
   if item and _inside(item["fixture"]["date"],start,end): items.append(item)
  return items,None
 except (httpx.HTTPError,ValueError) as exc:
  return [],f"SportScore unavailable ({type(exc).__name__})"

async def _openfootball(client: httpx.AsyncClient, season: int, start: date, end: date, league: str|None):
 folder=f"{season}-{str(season+1)[-2:]}"
 selected=[(cid,m) for cid,m in COMPETITIONS.items() if m["file"] and (not league or cid==str(league))]
 async def one(cid: str,meta: dict[str,Any]):
  try:
   r=await client.get(f"{OPENFOOTBALL}/{folder}/{meta['file']}")
   if r.status_code==404: return []
   r.raise_for_status(); payload=r.json()
   matches=payload.get("matches",[]) if isinstance(payload,dict) else []
   return [v for m in matches if _inside(m.get("date"),start,end) if (v:=normalize_openfootball_match(m,cid,meta["name"],season))]
  except (httpx.HTTPError,ValueError): return []
 batches=await asyncio.gather(*(one(cid,m) for cid,m in selected))
 return [v for batch in batches for v in batch],None

async def fetch_public_fixtures(*,league: str|None=None,season: str|None=None,date_value: str|None=None,from_date: str|None=None,to_date: str|None=None) -> dict[str,Any]:
 start,end=_window(date_value,from_date,to_date)
 year=int(season) if season and str(season).isdigit() else _season_start(start)
 if league and str(league) not in COMPETITIONS:
  return {"response":[],"paging":{"current":1,"total":1},"errors":{},"sources":{"OpenLigaDB":"unsupported_competition","OpenFootball":"unsupported_competition"}}
 key=f"{league or 'all'}:{year}:{start}:{end}"
 async with _CACHE_LOCK:
  cached=_CACHE.get(key)
  if cached and time.monotonic()-cached[0]<CACHE_SECONDS: return cached[1]
 headers={"User-Agent":"OMEGAPLUS-Hybrid/1.0 public fixture fallback","Accept":"application/json"}
 async with httpx.AsyncClient(timeout=9.0,headers=headers,follow_redirects=True) as client:
  liga,football,sportscore=await asyncio.gather(
   _openliga(client,year,start,end,league),
   _openfootball(client,year,start,end,league),
   _sportscore(client,start,end) if league is None else asyncio.sleep(0, result=([],None)),
  )
 merged={}
 for item in football[0]+liga[0]+sportscore[0]:
  fx=item["fixture"]; teams=item["teams"]
  k="|".join((str(fx.get("date") or "")[:10],teams["home"]["name"].casefold(),teams["away"]["name"].casefold()))
  merged[k]=item # SportScore is applied last and wins when it has a fresher live state.
 fixtures=sorted(merged.values(),key=lambda x:(x["fixture"].get("date") or "",x["league"]["name"],x["teams"]["home"]["name"]))
 result={"response":fixtures,"paging":{"current":1,"total":1},"errors":{},
 "sources":{"SportScore":{"status":"available" if sportscore[0] else ("error" if sportscore[1] else "no_matching_fixtures"),"count":len(sportscore[0]),"note":"Live and recent scores; visible Powered by SportScore attribution required."},
 "OpenLigaDB":{"status":"available" if liga[0] else ("error" if liga[1] else "no_matching_fixtures"),"count":len(liga[0]),"note":"Community-maintained; kickoff times/results where supplied."},
 "OpenFootball":{"status":"available" if football[0] else "no_matching_fixtures","count":len(football[0]),"note":"Schedule supplement, date-only; not a live-score source."},
 "OpenLigaDB_error":liga[1],"SportScore_error":sportscore[1]},
 "data_freshness":{"retrieved_at":datetime.now(timezone.utc).isoformat(),"cache_seconds":CACHE_SECONDS,"window_start":start.isoformat(),"window_end":end.isoformat()}}
 async with _CACHE_LOCK: _CACHE[key]=(time.monotonic(),result)
 return result

def public_competitions(season: str | int | None = None) -> list[dict[str, Any]]:
    """Return the competition discovery subset supported by the public fallback."""
    today = datetime.now(timezone.utc).date()
    year = int(season) if season is not None and str(season).isdigit() else _season_start(today)
    countries = {
        "39": "England", "40": "England", "78": "Germany", "79": "Germany",
        "140": "Spain", "135": "Italy", "61": "France", "88": "Netherlands",
        "94": "Portugal", "2": "World", "3": "World",
    }
    items = []
    for competition_id, meta in COMPETITIONS.items():
        items.append({
            "league": {
                "id": int(competition_id),
                "name": meta["name"],
                "type": "League",
                "logo": "",
            },
            "country": {
                "name": countries.get(competition_id, "International"),
                "code": "",
                "flag": "",
            },
            "seasons": [{
                "year": year,
                "current": True,
                "start": f"{year}-07-01",
                "end": f"{year + 1}-06-30",
            }],
            "_source": "Public Fixture Sources",
        })
    return items
