/********************************************************************************
 *                                                                              *
 *  (c) Copyright 2010 Verizon Communications USA and The Open University UK    *
 *                                                                              *
 *  This software is freely distributed in accordance with                      *
 *  the GNU Lesser General Public (LGPL) license, version 3 or later            *
 *  as published by the Free Software Foundation.                               *
 *  For details see LGPL: http://www.fsf.org/licensing/licenses/lgpl.html       *
 *               and GPL: http://www.fsf.org/licensing/licenses/gpl-3.0.html    *
 *                                                                              *
 *  This software is provided by the copyright holders and contributors "as is" *
 *  and any express or implied warranties, including, but not limited to, the   *
 *  implied warranties of merchantability and fitness for a particular purpose  *
 *  are disclaimed. In no event shall the copyright owner or contributors be    *
 *  liable for any direct, indirect, incidental, special, exemplary, or         *
 *  consequential damages (including, but not limited to, procurement of        *
 *  substitute goods or services; loss of use, data, or profits; or business    *
 *  interruption) however caused and on any theory of liability, whether in     *
 *  contract, strict liability, or tort (including negligence or otherwise)     *
 *  arising in any way out of the use of this software, even if advised of the  *
 *  possibility of such damage.                                                 *
 *                                                                              *
 ********************************************************************************/

package com.compendium.core.db;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;

import org.junit.After;
import org.junit.Assume;
import org.junit.Test;

import com.compendium.core.ICoreConstants;
import com.compendium.core.datamodel.UserProfile;

/**
 * Tests that DBSearch.matchAttrib omits the JDBC escape clause on MySQL (upstream issue #235)
 * and is unchanged for other databases.
 * <p>
 * The tests that need a live MySQL/MariaDB server are skipped unless the environment variable
 * CNG_TEST_MYSQL_URL is set (plus CNG_TEST_MYSQL_USER and CNG_TEST_MYSQL_PASSWORD).
 */
public class DBSearchEscapeTest {

	private static final String TABLE = "CngEscapeTest";

	// Pre-change (Derby) output for attrib [Node.Label, Node.Detail], keywords ["a*","b"], "AND"
	private static final String DERBY_A = " (  ( Node.Label Like 'a%' { ESCAPE '\\' }  AND Node.Label Like 'b' { ESCAPE '\\' } )  OR ( Node.Detail Like 'a%' { ESCAPE '\\' }  AND Node.Detail Like 'b' { ESCAPE '\\' } )  ) ";
	// Pre-change (Derby) output for attrib [Node.Label], keywords ["x"], "OR"
	private static final String DERBY_B = " (  ( Node.Label Like 'x' { ESCAPE '\\' }  )  ) ";

	// Same as above with every escape clause removed (MySQL)
	private static final String MYSQL_A = " (  ( Node.Label Like 'a%'  AND Node.Label Like 'b' )  OR ( Node.Detail Like 'a%'  AND Node.Detail Like 'b' )  ) ";
	private static final String MYSQL_B = " (  ( Node.Label Like 'x'  )  ) ";

	private Connection con = null;

	private static Vector vec(Object... items) {
		Vector v = new Vector();
		for (Object o : items) {
			v.addElement(o);
		}
		return v;
	}

	private static String queryA(int type) {
		return DBSearch.matchAttrib(vec("Node.Label", "Node.Detail"), vec("a*", "b"), "AND", type);
	}

	private static String queryB(int type) {
		return DBSearch.matchAttrib(vec("Node.Label"), vec("x"), "OR", type);
	}

	@Test
	public void derbyOutputIsUnchanged() {
		assertEquals(DERBY_A, queryA(ICoreConstants.DERBY_DATABASE));
		assertEquals(DERBY_B, queryB(ICoreConstants.DERBY_DATABASE));
	}

	@Test
	public void unknownTypeBehavesLikeDerby() {
		assertEquals(queryA(ICoreConstants.DERBY_DATABASE), queryA(-1));
		assertEquals(queryB(ICoreConstants.DERBY_DATABASE), queryB(-1));
	}

	@Test
	public void mysqlOutputHasNoEscapeClause() {
		String a = queryA(ICoreConstants.MYSQL_DATABASE);
		String b = queryB(ICoreConstants.MYSQL_DATABASE);
		assertFalse(a.contains("ESCAPE"));
		assertFalse(a.contains("{"));
		assertFalse(b.contains("ESCAPE"));
		assertFalse(b.contains("{"));
		assertEquals(MYSQL_A, a);
		assertEquals(MYSQL_B, b);
	}

	@Test
	public void emptyKeywordsReturnNull() {
		assertNull(DBSearch.matchAttrib(vec("Node.Label"), new Vector(), "OR", ICoreConstants.DERBY_DATABASE));
		assertNull(DBSearch.matchAttrib(vec("Node.Label"), new Vector(), "OR", ICoreConstants.MYSQL_DATABASE));
	}

	@Test
	public void userProfileKeywordLosesClauseOnMysqlOnly() {
		UserProfile user = new UserProfile("id1", 0);
		user.setUserName("bob");
		Vector attrib = vec("Node.Author");
		Vector kw = vec(user);
		assertEquals(" (  ( Node.Author Like 'bob' { ESCAPE '\\' }  )  ) ",
				DBSearch.matchAttrib(attrib, kw, "OR", ICoreConstants.DERBY_DATABASE));
		assertEquals(" (  ( Node.Author Like 'bob'  )  ) ",
				DBSearch.matchAttrib(attrib, kw, "OR", ICoreConstants.MYSQL_DATABASE));
	}

	// ---- live MySQL / MariaDB tests ----

	private void connect() throws Exception {
		String url = System.getenv("CNG_TEST_MYSQL_URL");
		Assume.assumeTrue(url != null && url.length() > 0);
		Class.forName("com.mysql.jdbc.Driver");
		con = DriverManager.getConnection(url, System.getenv("CNG_TEST_MYSQL_USER"), System.getenv("CNG_TEST_MYSQL_PASSWORD"));
		Statement st = con.createStatement();
		try {
			st.executeUpdate("DROP TABLE IF EXISTS " + TABLE);
			st.executeUpdate("CREATE TABLE " + TABLE + " (NodeID VARCHAR(50), Label LONGTEXT, CurrentStatus INTEGER)");
			String[] labels = { "another thing", "Another Thing", "idea", "Idea", "100% done", "a_b", "axb" };
			for (int i = 0; i < labels.length; i++) {
				st.executeUpdate("INSERT INTO " + TABLE + " VALUES ('n" + i + "', '" + labels[i] + "', 0)");
			}
		} finally {
			st.close();
		}
	}

	@After
	public void cleanUp() {
		if (con != null) {
			try {
				Statement st = con.createStatement();
				try {
					st.executeUpdate("DROP TABLE IF EXISTS " + TABLE);
				} finally {
					st.close();
				}
			} catch (SQLException e) {
				// ignore
			}
			try {
				con.close();
			} catch (SQLException e) {
				// ignore
			}
			con = null;
		}
	}

	private String sql(Vector kw, String conj, int type) {
		return "SELECT Label FROM " + TABLE + " WHERE "
				+ DBSearch.matchAttrib(vec("Label"), kw, conj, type) + " AND ( CurrentStatus = 0) ";
	}

	private Set<String> run(String query) throws SQLException {
		Set<String> result = new TreeSet<String>();
		Statement st = con.createStatement();
		try {
			ResultSet rs = st.executeQuery(query);
			while (rs.next()) {
				result.add(rs.getString(1));
			}
		} finally {
			st.close();
		}
		return result;
	}

	private static Set<String> set(String... items) {
		Set<String> s = new TreeSet<String>();
		for (String i : items) {
			s.add(i);
		}
		return s;
	}

	private Set<String> mysql(Vector kw, String conj) throws SQLException {
		return run(sql(kw, conj, ICoreConstants.MYSQL_DATABASE));
	}

	@Test
	public void liveExactKeyword() throws Exception {
		connect();
		assertEquals(set("idea", "Idea"), mysql(vec("idea"), "OR"));
	}

	@Test
	public void liveWildcardKeyword() throws Exception {
		connect();
		assertEquals(set("another thing", "Another Thing"), mysql(vec("another*"), "OR"));
	}

	@Test
	public void liveLiteralPercent() throws Exception {
		connect();
		assertEquals(set("100% done"), mysql(vec("100%*"), "OR"));
	}

	@Test
	public void liveLiteralUnderscore() throws Exception {
		connect();
		assertEquals(set("a_b"), mysql(vec("a_b"), "OR"));
	}

	@Test
	public void liveOrWithMatchAll() throws Exception {
		connect();
		assertEquals(set("another thing", "Another Thing", "idea", "Idea", "100% done", "a_b", "axb"),
				mysql(vec("idea", "*"), "OR"));
	}

	@Test
	public void liveAndWithNoCommonMatch() throws Exception {
		connect();
		assertEquals(set(), mysql(vec("idea", "another*"), "AND"));
	}

	@Test
	public void liveDerbyFormFailsOnMysql() throws Exception {
		connect();
		try {
			run(sql(vec("idea"), "OR", ICoreConstants.DERBY_DATABASE));
			fail("expected the JDBC escape clause to be rejected by MySQL");
		} catch (SQLException e) {
			// expected: this is the bug being fixed
		}
	}
}
