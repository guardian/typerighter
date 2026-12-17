package db
import model.TagForm
import play.api.libs.json.{Format, Json}
import scalikejdbc._
import utils.{DbException, NotFoundException}

import scala.util.Try
import scala.util.{Failure, Success}

case class Tag(
    id: Option[Int],
    name: String
)
case class TagWithRuleCount(
    id: Option[Int],
    name: String,
    ruleCount: Int
)
object Tags extends SQLSyntaxSupport[Tag] {
  implicit val format: Format[Tag] = Json.format[Tag]

  override val tableName = "tags"

  override val columns = Seq("id", "name")

  val t = Tags.syntax("t")
  val rtd = RuleTagDraft.syntax("rtd")

  def fromResultName(r: ResultName[Tag])(rs: WrappedResultSet): Tag =
    autoConstruct(rs, r)

  def find(id: Int)(implicit session: DBSession = autoSession): Option[Tag] = {
    withSQL {
      select.from(Tags as t).where.eq(t.id, id)
    }.map(Tags.fromResultName(t.resultName)).single().apply()
  }

  def findAll()(implicit session: DBSession = autoSession): List[Tag] = {
    withSQL(select.from(Tags as t).orderBy(t.id))
      .map(Tags.fromResultName(t.resultName))
      .list()
      .apply()
  }

  def findAllWithRuleCounts()(implicit session: DBSession = autoSession): List[TagWithRuleCount] = {
    withSQL {
      select(t.id, t.name, sqls"COUNT(DISTINCT(${rtd.ruleId})) as rule_count")
        .from(Tags as t)
        .leftJoin(RuleTagDraft as rtd)
        .on(t.id, rtd.tagId)
        .groupBy(t.id)
        .orderBy(t.id)
    }.map(rs => (TagWithRuleCount(Some(rs.int("id")), rs.string("name"), rs.int("rule_count"))))
      .list()
      .apply()
  }

  def countAll()(implicit session: DBSession = autoSession): Long = {
    withSQL(select(sqls.count).from(Tags as t)).map(rs => rs.long(1)).single().apply().get
  }

  def findBy(where: SQLSyntax)(implicit session: DBSession = autoSession): Option[Tag] = {
    withSQL {
      select.from(Tags as t).where.append(where)
    }.map(Tags.fromResultName(t.resultName)).single().apply()
  }

  def findAllBy(where: SQLSyntax)(implicit session: DBSession = autoSession): List[Tag] = {
    withSQL {
      select.from(Tags as t).where.append(where)
    }.map(Tags.fromResultName(t.resultName)).list().apply()
  }

  def countBy(where: SQLSyntax)(implicit session: DBSession = autoSession): Long = {
    withSQL {
      select(sqls.count).from(Tags as t).where.append(where)
    }.map(_.long(1)).single().apply().get
  }

  def create(
      name: String
  )(implicit session: DBSession = autoSession): Try[Tag] = {
    val generatedKey = withSQL {
      insert
        .into(Tags)
        .namedValues(
          column.name -> name
        )
    }.updateAndReturnGeneratedKey().apply()
    find(generatedKey.toInt) match {
      case Some(rule) => Success(rule)
      case None       =>
        Failure(
          new Exception(
            s"Attempted to create a tag with id $generatedKey, but no result found attempting to read it back"
          )
        )
    }
  }

  def createFromTagForm(tagForm: TagForm)(implicit
      session: DBSession = autoSession
  ) = {
    Tags.create(
      name = tagForm.name
    )
  }

  def updateFromTagForm(id: Int, tagForm: TagForm)(implicit
      session: DBSession = autoSession
  ): Either[Exception, Tag] = {
    val tag = Tags
      .find(id)
      .toRight(NotFoundException("Rule not found matching ID"))
      .map(existingRule =>
        existingRule.copy(
          name = tagForm.name
        )
      )
    tag match {
      case Right(tag) => {
        Tags.save(tag) match {
          case Left(e)       => Left(e)
          case Right(dbRule) => Right(dbRule)
        }
      }
      case Left(result) => Left(result)
    }
  }

  def batchInsert(
      entities: collection.Seq[Tag]
  )(implicit session: DBSession = autoSession): List[Int] = {
    val params: collection.Seq[Seq[(Symbol, Any)]] = entities.map(entity =>
      Seq(
        Symbol("name") -> entity.name
      )
    )
    SQL(s"""insert into $tableName(
      name
    ) values (
      {name}
    )""").batchByName(params.toSeq: _*).apply[List]()
  }

  def save(
      entity: Tag
  )(implicit session: DBSession = autoSession): Either[Exception, Tag] = {
    withSQL {
      update(Tags)
        .set(
          column.id -> entity.id,
          column.name -> entity.name
        )
        .where
        .eq(column.id, entity.id)
    }.update().apply()

    find(entity.id.get)
      .toRight(
        DbException(s"Error updating rule with id ${entity.id}: could not read updated rule")
      )
  }

  def destroy(entity: Tag)(implicit session: DBSession = autoSession): Int = {
    withSQL {
      delete.from(Tags).where.eq(column.id, entity.id)
    }.update().apply()
  }

  /** Delete a tag and its draft and live rule associations atomically. When called with a session
    * that has no active transaction (e.g. `DB.autoCommit`), the deletes run in a new local
    * transaction on the default pool, using a separate connection. When called with a session that
    * is already in a transaction, they run within it.
    */
  def destroyWithAssociations(entity: Tag)(implicit session: DBSession = autoSession): Int = {
    def destroyAllRows(s: DBSession): Int = {
      val tagId = entity.id.get
      RuleTagDraft.destroyForTag(tagId)(s)
      RuleTagLive.destroyForTag(tagId)(s)
      destroy(entity)(s)
    }

    session match {
      case txSession if txSession.tx.isDefined => destroyAllRows(txSession)
      case noTxSession                         => DB.localTx(destroyAllRows(_))
    }
  }

  def destroyAll()(implicit session: DBSession = autoSession): Int = {
    withSQL {
      delete.from(Tags)
    }.update().apply()
  }
}
