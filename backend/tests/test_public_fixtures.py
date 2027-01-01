import unittest
from app.public_fixtures import _window, normalize_openfootball_match, normalize_openligadb_match, normalize_sportscore_match

class PublicFixtureAdapterTests(unittest.TestCase):
 def test_openliga_preserves_exact_kickoff_and_score(self):
  item=normalize_openligadb_match({"matchID":123,"matchDateTimeUTC":"2027-01-02T15:00:00Z","leagueName":"Premier League","leagueSeason":2026,"matchIsFinished":True,"team1":{"teamName":"Home FC"},"team2":{"teamName":"Away FC"},"matchResults":[{"resultTypeID":2,"pointsTeam1":2,"pointsTeam2":1}]})
  self.assertEqual(item["fixture"]["date"],"2027-01-02T15:00:00Z")
  self.assertEqual(item["goals"],{"home":2,"away":1})
  self.assertEqual(item["_time_precision"],"timestamp")
 def test_openliga_does_not_publish_half_time_as_final_score(self):
  item=normalize_openligadb_match({"matchID":124,"matchDateTime":"2027-01-02T15:00:00","leagueName":"Premier League","leagueSeason":2026,"matchIsFinished":False,"team1":{"teamName":"Home FC"},"team2":{"teamName":"Away FC"},"matchResults":[{"resultTypeID":1,"pointsTeam1":1,"pointsTeam2":0}]})
  self.assertEqual(item["goals"],{"home":None,"away":None})
  self.assertEqual(item["fixture"]["status"]["short"],"NS")
  self.assertEqual(item["fixture"]["date"],"2027-01-02")
  self.assertEqual(item["_time_precision"],"date_only")
 def test_openfootball_never_invents_kickoff(self):
  item=normalize_openfootball_match({"date":"2027-01-02","team1":"Home FC","team2":"Away FC","score":{}},"39","Premier League",2026)
  self.assertEqual(item["fixture"]["date"],"2027-01-02")
  self.assertEqual(item["_time_precision"],"date_only")
  self.assertEqual(item["fixture"]["status"]["short"],"NS")
 def test_finished_openfootball_score(self):
  item=normalize_openfootball_match({"date":"2027-01-02","team1":"Home FC","team2":"Away FC","score":{"ft":[3,0]}},"39","Premier League",2026)
  self.assertEqual(item["goals"],{"home":3,"away":0})
 def test_openfootball_array_score_is_not_misread_as_a_final_result(self):
  item=normalize_openfootball_match({"date":"2027-01-02","team1":"Home FC","team2":"Away FC","score":[0,0]},"39","Premier League",2026)
  self.assertEqual(item["goals"],{"home":None,"away":None})
  self.assertEqual(item["fixture"]["status"]["short"],"NS")
 def test_sportscore_preserves_live_status_score_and_exact_utc_kickoff(self):
  item=normalize_sportscore_match({"home":"Kashima Antlers","away":"Gamba Osaka","time":"2027-01-01T04:45:00Z","status":"live","status_text":"Extra time","home_score":"0","away_score":"0","live_minute":"ET","competition":"Japanese Emperor's Cup","country":"Japan","url":"https://sportscore.com/football/match/example"})
  self.assertEqual(item["fixture"]["date"],"2027-01-01T04:45:00Z")
  self.assertEqual(item["fixture"]["status"]["short"],"ET")
  self.assertEqual(item["goals"],{"home":0,"away":0})
  self.assertEqual(item["_source"],"SportScore")
  self.assertEqual(item["_time_precision"],"timestamp")
 def test_sportscore_rejects_missing_timezone_and_team_names(self):
  self.assertIsNone(normalize_sportscore_match({"home":"A","away":"B","time":"2027-01-01T04:45:00","status":"live"}))
  self.assertIsNone(normalize_sportscore_match({"home":"","away":"B","time":"2027-01-01T04:45:00Z"}))
 def test_invalid_date_ranges_fail_closed(self):
  with self.assertRaises(ValueError): _window(None,"2027-01-10","2027-02-20")
  with self.assertRaises(ValueError): _window(None,"2027-01-10","2027-01-01")

if __name__=="__main__": unittest.main()
